package fit.iuh.se.hshealthrecord.service.user.impl;

import fit.iuh.se.hshealthrecord.dto.message.RecordProcessingMessage;
import fit.iuh.se.hshealthrecord.dto.request.AiCallbackRequest;
import fit.iuh.se.hshealthrecord.dto.request.PresignedUrlRequest;
import fit.iuh.se.hshealthrecord.dto.response.HealthRecordResponse;
import fit.iuh.se.hshealthrecord.dto.response.HealthStatItemResponse;
import fit.iuh.se.hshealthrecord.dto.response.HealthStatisticsResponse;
import fit.iuh.se.hshealthrecord.dto.response.PresignedUrlResponse;
import fit.iuh.se.hshealthrecord.entity.HealthRecord;
import fit.iuh.se.hshealthrecord.entity.enums.PredictionLabel;
import fit.iuh.se.hshealthrecord.entity.enums.RecordFailureCode;
import fit.iuh.se.hshealthrecord.entity.enums.RecordStatus;
import fit.iuh.se.hshealthrecord.event.HealthRecordAnalyzedEvent;
import fit.iuh.se.hshealthrecord.event.HealthRecordAvailableForCareEvent;
import fit.iuh.se.hshealthrecord.mapper.HealthRecordMapper;
import fit.iuh.se.hshealthrecord.repository.HealthRecordRepository;
import fit.iuh.se.hshealthrecord.service.user.HealthRecordService;
import fit.iuh.se.hsshared.advice.entity.AppException;
import fit.iuh.se.hsshared.advice.entity.enums.ErrorCode;
import fit.iuh.se.hsshared.dto.response.PageResponse;
import fit.iuh.se.hsshared.service.s3.S3Service;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
public class HealthRecordServiceImpl implements HealthRecordService {

    private final HealthRecordRepository repository;
    private final HealthRecordMapper mapper;
    private final S3Service s3Service;
    private final RabbitTemplate rabbitTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final org.springframework.data.redis.core.StringRedisTemplate redisTemplate;
    private final tools.jackson.databind.ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    @Value("${app.rabbitmq.exchange:health.record.exchange}")
    private String exchange;

    @Value("${app.rabbitmq.routing-key.processing:health.record.process.routing}")
    private String routingKey;

    @Override
    @Transactional
    public PresignedUrlResponse createPresignedUploadUrl(Long userId, PresignedUrlRequest request) {
        log.info("Creating presigned URL for user {} with file {}", userId, request.getFileName());

        String s3Key = s3Service.generateObjectKey(S3Service.FOLDER_RECORDS, userId, request.getFileName());
        String uploadUrl = s3Service.generatePresignedUploadUrl(s3Key, "text/csv");

        HealthRecord record = HealthRecord.builder()
                .userId(userId)
                .fileName(request.getFileName())
                .s3FileKey(s3Key)
                .fileSize(request.getFileSize())
                .status(RecordStatus.PENDING_UPLOAD)
                .build();

        record = repository.save(record);

        return PresignedUrlResponse.builder()
                .recordId(record.getId())
                .uploadUrl(uploadUrl)
                .s3Key(s3Key)
                .build();
    }

    @Override
    @Transactional
    public HealthRecordResponse confirmUpload(Long userId, Long recordId) {
        log.info("Confirming upload for record {} by user {}", recordId, userId);
        HealthRecord record = repository.findByIdAndUserId(recordId, userId)
                .orElseThrow(() -> new AppException(ErrorCode.HEALTH_RECORD_NOT_FOUND));

        if (record.getStatus() != RecordStatus.PENDING_UPLOAD) {
            log.info("Record {} already in status {}, returning existing state (idempotent confirm)", recordId, record.getStatus());
            return mapper.toResponse(record);
        }

        record.setStatus(RecordStatus.PROCESSING);
        record = repository.save(record);

        log.info("Record {} status updated to PROCESSING. Scheduling RabbitMQ event after commit...", recordId);
        RecordProcessingMessage message = RecordProcessingMessage.builder()
                .recordId(record.getId())
                .s3Key(record.getS3FileKey())
                .userId(record.getUserId())
                .fileName(record.getFileName())
                .build();
        sendProcessingMessageAfterCommit(message);
        publishAvailableForCare(record);

        return mapper.toResponse(record);
    }

    @Override
    public HealthRecordResponse uploadDirectAndProcess(Long userId, MultipartFile file) {
        log.info("Direct upload and process for user {} with file {}", userId, file != null ? file.getOriginalFilename() : "null");
        if (file == null || file.isEmpty()) {
            throw AppException.of(ErrorCode.INVALID_ARGUMENT, "detail.upload-file-empty");
        }
        String fileName = file.getOriginalFilename() != null ? file.getOriginalFilename().trim() : "health_record.csv";
        if (!fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".csv")) {
            throw AppException.of(ErrorCode.INVALID_ARGUMENT, "detail.upload-file-csv-only");
        }
        String s3Key = s3Service.generateObjectKey(S3Service.FOLDER_RECORDS, userId, fileName);
        // Upload S3 ngoài transaction để không giữ kết nối DB (HikariCP) suốt quá trình truyền mạng
        try {
            s3Service.uploadFileDirect(s3Key, file.getInputStream(), file.getSize(), file.getContentType() != null ? file.getContentType() : "text/csv");
        } catch (IOException e) {
            log.error("Error reading upload file: {}", e.getMessage(), e);
            throw new RuntimeException("Lỗi đọc file upload: " + e.getMessage(), e);
        }

        long fileSize = file.getSize();
        HealthRecord saved = transactionTemplate.execute(status -> {
            HealthRecord record = HealthRecord.builder()
                    .userId(userId)
                    .fileName(fileName)
                    .s3FileKey(s3Key)
                    .fileSize(fileSize)
                    .status(RecordStatus.PROCESSING)
                    .build();
            record = repository.save(record);

            log.info("Record {} saved via direct upload. Scheduling RabbitMQ event after commit...", record.getId());
            RecordProcessingMessage message = RecordProcessingMessage.builder()
                    .recordId(record.getId())
                    .s3Key(record.getS3FileKey())
                    .userId(record.getUserId())
                    .fileName(record.getFileName())
                    .build();
            sendProcessingMessageAfterCommit(message);
            publishAvailableForCare(record);
            return record;
        });

        return mapper.toResponse(saved);
    }

    private void sendProcessingMessageAfterCommit(RecordProcessingMessage message) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        rabbitTemplate.convertAndSend(exchange, routingKey, message);
                        log.info("Sent RecordProcessingMessage after commit to exchange '{}' with routingKey '{}': recordId={}",
                                exchange, routingKey, message.getRecordId());
                    } catch (Exception ex) {
                        log.error("Failed to publish RecordProcessingMessage after commit (recordId={}); StuckHealthRecordRecoveryJob will handle timeout if needed.",
                                message.getRecordId(), ex);
                    }
                }
            });
        } else {
            rabbitTemplate.convertAndSend(exchange, routingKey, message);
            log.info("Sent RecordProcessingMessage to exchange '{}' with routingKey '{}': recordId={}",
                    exchange, routingKey, message.getRecordId());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public HealthRecordResponse getRecordById(Long userId, Long recordId) {
        HealthRecord record = repository.findByIdAndUserId(recordId, userId)
                .orElseThrow(() -> new AppException(ErrorCode.HEALTH_RECORD_NOT_FOUND));
        return mapper.toResponse(record);
    }

    @Override
    @Transactional(readOnly = true)
    public PresignedUrlResponse getRecordDownloadUrl(Long userId, Long recordId) {
        log.info("Generating download URL for record {} by user {}", recordId, userId);
        HealthRecord record = repository.findByIdAndUserId(recordId, userId)
                .orElseThrow(() -> new AppException(ErrorCode.HEALTH_RECORD_NOT_FOUND));

        if (record.getS3FileKey() == null || record.getS3FileKey().isBlank()) {
            throw AppException.of(ErrorCode.ENTITY_NOT_FOUND, "detail.health-record-file-missing");
        }

        String downloadUrl = s3Service.generatePresignedDownloadUrl(record.getS3FileKey());

        return PresignedUrlResponse.builder()
                .recordId(record.getId())
                .uploadUrl(downloadUrl) // Giữ uploadUrl để tương thích ngược với client hiện tại
                .downloadUrl(downloadUrl)
                .s3Key(record.getS3FileKey())
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<HealthRecordResponse> getMyRecords(Long userId, Pageable pageable) {
        Page<HealthRecordResponse> page = repository.findByUserIdOrderByCreatedAtDesc(userId, pageable)
                .map(mapper::toListResponse);
        return new PageResponse<>(page);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<HealthRecordResponse> getMyRecords(Long userId, String keyword, String filter, Pageable pageable) {
        String normalizedKw = keyword != null ? keyword.trim() : "";
        String normalizedFilter = filter != null ? filter.trim().toLowerCase() : "";
        boolean hasFilter = !normalizedKw.isEmpty()
                || (!normalizedFilter.isEmpty() && !"all".equals(normalizedFilter));

        if (!hasFilter) {
            return getMyRecords(userId, pageable);
        }

        Specification<HealthRecord> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("userId"), userId));
            if (!normalizedKw.isEmpty()) {
                predicates.add(cb.like(cb.lower(root.get("fileName")), "%" + normalizedKw.toLowerCase() + "%"));
            }
            switch (normalizedFilter) {
                case "normal" -> predicates.add(cb.equal(root.get("predictionLabel"), PredictionLabel.NORMAL));
                case "warning" -> predicates.add(cb.or(
                        cb.equal(root.get("predictionLabel"), PredictionLabel.AFIB),
                        cb.equal(root.get("predictionLabel"), PredictionLabel.AFIB_SUSPECTED),
                        cb.isTrue(root.get("afAlert"))));
                case "processing" -> predicates.add(cb.or(
                        cb.equal(root.get("status"), RecordStatus.PROCESSING),
                        cb.equal(root.get("status"), RecordStatus.PENDING_UPLOAD)));
                default -> {
                }
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        Page<HealthRecordResponse> page = repository.findAll(spec, pageable).map(mapper::toListResponse);
        return new PageResponse<>(page);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<HealthRecordResponse> getLatestRecord(Long userId) {
        return repository.findFirstByUserIdOrderByCreatedAtDesc(userId)
                .map(mapper::toResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public long countRecords(Long userId) {
        return repository.countByUserId(userId);
    }

    @Override
    @Transactional
    public HealthRecordResponse updateAiResult(AiCallbackRequest request) {
        log.info("Updating AI result for record {}", request.getRecordId());
        HealthRecord record = repository.findById(request.getRecordId())
                .orElseThrow(() -> new AppException(ErrorCode.HEALTH_RECORD_NOT_FOUND));

        if (record.getStatus() == RecordStatus.COMPLETED) {
            log.info("Record {} already COMPLETED, ignoring duplicate AI callback", record.getId());
            return mapper.toResponse(record);
        }

        Boolean afAlert = request.getAfAlert() != null
                ? request.getAfAlert()
                : extractAfAlertFromJson(request.getHrvFeaturesJson());

        record.setPredictionLabel(request.getPredictionLabel());
        record.setConfidence(request.getConfidence());
        record.setHrvFeaturesJson(request.getHrvFeaturesJson());
        record.setAfAlert(afAlert);
        if (request.getModelVersion() != null && !request.getModelVersion().isBlank()) {
            record.setModelVersion(request.getModelVersion().trim());
        }
        record.setStatus(RecordStatus.COMPLETED);
        record = repository.save(record);

        try {
            bumpUserCacheVersion(record.getUserId());
        } catch (Exception e) {
            log.warn("Lỗi xoá cache lịch sử ngày: {}", e.getMessage());
        }

        log.info("Record {} completed AI analysis with result: {}, afAlert: {}", record.getId(), record.getPredictionLabel(), afAlert);
        eventPublisher.publishEvent(HealthRecordAnalyzedEvent.builder()
                .recordId(record.getId())
                .userId(record.getUserId())
                .predictionLabel(record.getPredictionLabel())
                .confidence(record.getConfidence())
                .afAlert(afAlert)
                .analyzedAt(record.getUpdatedAt())
                .build());

        return mapper.toResponse(record);
    }

    private Boolean extractAfAlertFromJson(String hrvFeaturesJson) {
        if (hrvFeaturesJson == null || hrvFeaturesJson.isBlank()) {
            return null;
        }
        try {
            var node = objectMapper.readTree(hrvFeaturesJson);
            if (node != null && node.has("afAlert") && !node.get("afAlert").isNull()) {
                return node.get("afAlert").asBoolean();
            }
            if (node != null && node.has("windowAnalysis") && node.get("windowAnalysis").has("alert")) {
                return node.get("windowAnalysis").get("alert").asBoolean();
            }
        } catch (Exception e) {
            log.debug("Không trích xuất được afAlert từ hrvFeaturesJson: {}", e.getMessage());
        }
        return null;
    }

    @Override
    @Transactional
    public HealthRecordResponse markAsFailed(fit.iuh.se.hshealthrecord.dto.request.AiCallbackFailedRequest request) {
        log.info("Marking AI processing as failed for record {}", request.getRecordId());
        HealthRecord record = repository.findById(request.getRecordId())
                .orElseThrow(() -> new AppException(ErrorCode.HEALTH_RECORD_NOT_FOUND));

        if (record.getStatus() == RecordStatus.COMPLETED || record.getStatus() == RecordStatus.FAILED) {
            log.info("Record {} already in terminal status {}, ignoring fail callback", record.getId(), record.getStatus());
            return mapper.toResponse(record);
        }

        RecordFailureCode failureCode = request.getFailureCode() != null
                ? request.getFailureCode()
                : RecordFailureCode.SYSTEM_ERROR;

        record.setStatus(RecordStatus.FAILED);
        record.setFailureCode(failureCode);
        record.setErrorMessage(request.getErrorReason());

        record = repository.save(record);
        try {
            bumpUserCacheVersion(record.getUserId());
        } catch (Exception e) {
            log.warn("Lỗi cập nhật cache version khi bản ghi thất bại: {}", e.getMessage());
        }
        log.info("Record {} failed AI analysis (failureCode={}) with reason: {}",
                record.getId(), record.getFailureCode(), record.getErrorMessage());

        return mapper.toResponse(record);
    }

    private void publishAvailableForCare(HealthRecord record) {
        eventPublisher.publishEvent(HealthRecordAvailableForCareEvent.builder()
                .recordId(record.getId())
                .memberId(record.getUserId())
                .availableAt(Instant.now())
                .build());
    }

    @Override
    @Transactional(readOnly = true)
    public HealthStatisticsResponse getHealthStatistics(Long userId, String period, String referenceDate, String timezone) {
        ZoneId zoneId = resolveZoneId(timezone);

        // Parse reference date, default to now if not provided
        ZonedDateTime refZoned;
        try {
            if (referenceDate != null && !referenceDate.isEmpty()) {
                if (referenceDate.contains("T")) {
                    refZoned = ZonedDateTime.parse(referenceDate).withZoneSameInstant(zoneId);
                } else {
                    refZoned = LocalDate.parse(referenceDate).atStartOfDay(zoneId);
                }
            } else {
                refZoned = ZonedDateTime.now(zoneId);
            }
        } catch (Exception e) {
            log.warn("Failed to parse referenceDate: {}, using current time", referenceDate);
            refZoned = ZonedDateTime.now(zoneId);
        }

        ZonedDateTime startZoned;
        ZonedDateTime endZoned;
        int numOfItems;

        // Determine half-open time boundaries [from, to)
        switch (period.toUpperCase()) {
            case "DAY":
                startZoned = refZoned.truncatedTo(ChronoUnit.DAYS);
                endZoned = startZoned.plusDays(1);
                numOfItems = 24;
                break;
            case "WEEK":
                startZoned = refZoned.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).truncatedTo(ChronoUnit.DAYS);
                endZoned = startZoned.plusDays(7);
                numOfItems = 7;
                break;
            case "MONTH":
                startZoned = refZoned.with(TemporalAdjusters.firstDayOfMonth()).truncatedTo(ChronoUnit.DAYS);
                endZoned = startZoned.plusMonths(1);
                numOfItems = startZoned.toLocalDate().lengthOfMonth();
                break;
            case "YEAR":
            default:
                startZoned = refZoned.with(TemporalAdjusters.firstDayOfYear()).truncatedTo(ChronoUnit.DAYS);
                endZoned = startZoned.plusYears(1);
                numOfItems = 12;
                break;
        }

        Instant from = startZoned.toInstant();
        Instant to = endZoned.toInstant();

        List<HealthStatItemResponse> chartData = new ArrayList<>();

        // Initialize chart data with empty values
        for (int i = 1; i <= numOfItems; i++) {
            String label = String.valueOf(i);
            if (period.equalsIgnoreCase("DAY")) {
                label = (i - 1) + "h"; // 0h to 23h
            } else if (period.equalsIgnoreCase("WEEK")) {
                String[] days = {"T2", "T3", "T4", "T5", "T6", "T7", "CN"};
                label = days[i - 1];
            } else if (period.equalsIgnoreCase("YEAR")) {
                label = "T" + i; // T1 to T12
            }

            chartData.add(HealthStatItemResponse.builder()
                    .label(label)
                    .normalCount(0)
                    .afibRiskCount(0)
                    .uncertainCount(0)
                    .afibSuspectedCount(0)
                    .build());
        }

        boolean isPastPeriod = !endZoned.isAfter(ZonedDateTime.now(zoneId));
        long cacheVersion = getUserCacheVersion(userId);
        String cacheKey = String.format("stats:v%d:%d:%s:%s:%s",
                cacheVersion, userId, zoneId.getId(), period.toUpperCase(), startZoned.toLocalDate().toString());

        if (isPastPeriod) {
            try {
                String cachedData = redisTemplate.opsForValue().get(cacheKey);
                if (cachedData != null) {
                    return objectMapper.readValue(cachedData, HealthStatisticsResponse.class);
                }
            } catch (Exception e) {
                log.warn("Lỗi đọc cache thống kê: {}", e.getMessage());
            }
        }

        // Fetch aggregated data from PostgreSQL Native Queries
        List<fit.iuh.se.hshealthrecord.repository.HealthStatProjection> aggregatedStats;
        String pgTimezone = zoneId.getId(); // E.g., "Asia/Ho_Chi_Minh"

        aggregatedStats = switch (period.toUpperCase()) {
            case "DAY" -> repository.getStatsByDay(userId, from, to, pgTimezone);
            case "WEEK" -> repository.getStatsByWeek(userId, from, to, pgTimezone);
            case "MONTH" -> repository.getStatsByMonth(userId, from, to, pgTimezone);
            default -> repository.getStatsByYear(userId, from, to, pgTimezone);
        };

        int totalNormal = 0;
        int totalAfibRisk = 0;
        int totalUncertain = 0;
        int totalAfibSuspected = 0;

        // Map projection data to chartData
        for (fit.iuh.se.hshealthrecord.repository.HealthStatProjection stat : aggregatedStats) {
            if (stat.getStatGroup() == null) continue;

            int statGroup = stat.getStatGroup().intValue();
            int normalCount = stat.getNormalCount() != null ? stat.getNormalCount() : 0;
            int afibRiskCount = stat.getAfibRiskCount() != null ? stat.getAfibRiskCount() : 0;
            int uncertainCount = stat.getUncertainCount() != null ? stat.getUncertainCount() : 0;
            int afibSuspectedCount = stat.getAfibSuspectedCount() != null ? stat.getAfibSuspectedCount() : 0;

            int index = switch (period.toUpperCase()) {
                case "DAY" -> statGroup; // HOUR (0-23)
                case "WEEK" -> statGroup - 1; // ISODOW (1-7) -> (0-6)
                case "MONTH" -> statGroup - 1; // DAY (1-31) -> (0-30)
                default -> statGroup - 1; // MONTH (1-12) -> (0-11)
            }; // 0-based index in chartData list

            if (index >= 0 && index < chartData.size()) {
                HealthStatItemResponse item = chartData.get(index);
                item.setNormalCount(normalCount);
                item.setAfibRiskCount(afibRiskCount);
                item.setUncertainCount(uncertainCount);
                item.setAfibSuspectedCount(afibSuspectedCount);

                totalNormal += normalCount;
                totalAfibRisk += afibRiskCount;
                totalUncertain += uncertainCount;
                totalAfibSuspected += afibSuspectedCount;
            }
        }

        HealthStatisticsResponse response = HealthStatisticsResponse.builder()
                .chartData(chartData)
                .totalNormal(totalNormal)
                .totalAfibRisk(totalAfibRisk)
                .totalUncertain(totalUncertain)
                .totalAfibSuspected(totalAfibSuspected)
                .build();

        if (isPastPeriod) {
            try {
                redisTemplate.opsForValue().set(cacheKey, objectMapper.writeValueAsString(response), java.time.Duration.ofDays(30));
            } catch (Exception e) {
                log.warn("Lỗi lưu cache thống kê: {}", e.getMessage());
            }
        }

        return response;
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> getAvailableHistoryDates(Long userId, String timezone) {
        ZoneId zoneId = resolveZoneId(timezone);
        String pgTimezone = zoneId.getId();
        long cacheVersion = getUserCacheVersion(userId);
        String cacheKey = String.format("history:dates:v%d:%d:%s", cacheVersion, userId, pgTimezone);

        try {
            String cachedData = redisTemplate.opsForValue().get(cacheKey);
            if (cachedData != null) {
                return objectMapper.readValue(cachedData, new tools.jackson.core.type.TypeReference<List<String>>() {
                });
            }
        } catch (Exception e) {
            log.warn("Lỗi đọc cache lịch sử ngày: {}", e.getMessage());
        }

        List<String> dates = repository.findDistinctDatesByUserId(userId, pgTimezone);
        List<String> result = new ArrayList<>();
        for (String d : dates) {
            if (d != null) result.add(d);
        }

        try {
            redisTemplate.opsForValue().set(cacheKey, objectMapper.writeValueAsString(result), java.time.Duration.ofDays(7));
        } catch (Exception e) {
            log.warn("Lỗi lưu cache lịch sử ngày: {}", e.getMessage());
        }

        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<HealthRecordResponse> getRecordsByDate(Long userId, String date, String timezone) {
        ZoneId zoneId = resolveZoneId(timezone);

        LocalDate localDate;
        try {
            localDate = LocalDate.parse(date);
        } catch (Exception e) {
            throw AppException.of(ErrorCode.INVALID_ARGUMENT, "detail.date-format-invalid");
        }

        LocalDate today = LocalDate.now(zoneId);
        boolean isPastDate = localDate.isBefore(today);
        long cacheVersion = getUserCacheVersion(userId);
        String cacheKey = String.format("history:daily:v%d:%d:%s:%s", cacheVersion, userId, zoneId.getId(), date);

        if (isPastDate) {
            try {
                String cachedData = redisTemplate.opsForValue().get(cacheKey);
                if (cachedData != null) {
                    return objectMapper.readValue(cachedData, new tools.jackson.core.type.TypeReference<List<HealthRecordResponse>>() {
                    });
                }
            } catch (Exception e) {
                log.warn("Lỗi đọc cache lịch sử chi tiết: {}", e.getMessage());
            }
        }

        Instant startOfDay = localDate.atStartOfDay(zoneId).toInstant();
        Instant endOfDay = localDate.plusDays(1).atStartOfDay(zoneId).minusNanos(1).toInstant();

        List<HealthRecord> records = repository.findByUserIdAndCreatedAtBetweenOrderByCreatedAtDesc(userId, startOfDay, endOfDay);

        List<HealthRecordResponse> responses = new ArrayList<>();
        boolean allTerminal = true;
        for (HealthRecord record : records) {
            if (record.getStatus() != RecordStatus.COMPLETED && record.getStatus() != RecordStatus.FAILED) {
                allTerminal = false;
            }
            responses.add(mapper.toListResponse(record));
        }

        if (isPastDate && !responses.isEmpty() && allTerminal) {
            try {
                redisTemplate.opsForValue().set(cacheKey, objectMapper.writeValueAsString(responses), java.time.Duration.ofDays(30));
            } catch (Exception e) {
                log.warn("Lỗi lưu cache lịch sử chi tiết: {}", e.getMessage());
            }
        }

        return responses;
    }

    private long getUserCacheVersion(Long userId) {
        try {
            String val = redisTemplate.opsForValue().get("hr:ver:" + userId);
            return val != null ? Long.parseLong(val) : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }

    private void bumpUserCacheVersion(Long userId) {
        redisTemplate.opsForValue().increment("hr:ver:" + userId);
        redisTemplate.delete("history:dates:" + userId);
    }

    private ZoneId resolveZoneId(String timezone) {
        if (timezone == null || timezone.isBlank()) {
            return ZoneId.of("UTC");
        }
        try {
            return ZoneId.of(timezone.trim());
        } catch (DateTimeException e) {
            throw AppException.of(ErrorCode.INVALID_PARAMETER, "detail.statistics-timezone-invalid", timezone);
        }
    }
}
