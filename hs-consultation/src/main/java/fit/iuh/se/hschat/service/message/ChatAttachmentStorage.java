package fit.iuh.se.hschat.service.message;

import fit.iuh.se.hschat.entity.PendingChatAttachment;
import fit.iuh.se.hschat.repository.ConsultationMessageRepository;
import fit.iuh.se.hschat.repository.PendingChatAttachmentRepository;
import fit.iuh.se.hschat.security.ChatAttachmentCipher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import java.time.Instant;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import fit.iuh.se.hsshared.advice.entity.AppException;
import fit.iuh.se.hsshared.advice.entity.enums.ErrorCode;

@Service
@Slf4j
public class ChatAttachmentStorage {
    public static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final DateTimeFormatter FILE_TIMESTAMP = DateTimeFormatter
            .ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT).withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private final S3Client s3;
    private final ChatAttachmentCipher cipher;
    private final PendingChatAttachmentRepository pending;
    private final ConsultationMessageRepository messages;
    private final String bucket;
    private final String region;

    public ChatAttachmentStorage(S3Client s3, ChatAttachmentCipher cipher,
            PendingChatAttachmentRepository pending, ConsultationMessageRepository messages,
            @Value("${app.chat.attachments.bucket}") String bucket,
            @Value("${aws.s3.region:us-east-1}") String region) {
        this.s3 = s3;
        this.cipher = cipher;
        this.pending = pending;
        this.messages = messages;
        this.bucket = bucket;
        this.region = region;
    }

    public String upload(Long sessionId, String messageId, String originalName, byte[] plaintext) {
        if (plaintext.length == 0 || plaintext.length > MAX_BYTES) throw new IllegalArgumentException("Invalid attachment size");
        String name = ChatAttachmentPolicy.safeName(originalName).replaceAll("[^\\p{L}\\p{N}._-]", "_");
        int dot = name.lastIndexOf('.');
        String extension = dot > 0 ? name.substring(dot).toLowerCase(Locale.ROOT) : "";
        String stem = dot > 0 ? name.substring(0, dot) : name;
        stem = stem.substring(0, Math.min(stem.length(), 120));
        String key = "sessions/" + sessionId + "/"
                + stem + "_" + FILE_TIMESTAMP.format(Instant.now()) + extension + ".enc";
        pending.save(new PendingChatAttachment(messageId, key, Instant.now()));
        byte[] encrypted = cipher.encrypt(plaintext, key);
        try {
            putEncrypted(key, encrypted);
        } catch (S3Exception e) {
            if (!(e instanceof NoSuchBucketException) && (e.statusCode() != 404 || !"NoSuchBucket".equals(errorCode(e))))
                throw unavailable(e);
            // A new private bucket needs no anonymous-read policy or public ACL.
            try {
                ensureBucket();
                putEncrypted(key, encrypted);
            } catch (RuntimeException retryFailure) {
                throw unavailable(retryFailure);
            }
        } catch (software.amazon.awssdk.core.exception.SdkClientException e) {
            throw unavailable(e);
        }
        return key;
    }

    private void putEncrypted(String key, byte[] encrypted) {
        s3.putObject(PutObjectRequest.builder().bucket(bucket).key(key)
                .overrideConfiguration(configuration -> configuration.putHeader("If-None-Match", "*"))
                .contentType("application/octet-stream").build(), RequestBody.fromBytes(encrypted));
    }

    private synchronized void ensureBucket() {
        try {
            s3.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
            return;
        } catch (S3Exception e) {
            if (e.statusCode() != 404) throw e;
        }
        var request = CreateBucketRequest.builder().bucket(bucket);
        if (!"us-east-1".equals(region)) request.createBucketConfiguration(
                CreateBucketConfiguration.builder().locationConstraint(region).build());
        try {
            s3.createBucket(request.build());
        } catch (S3Exception e) {
            // Another backend instance may have created the same bucket concurrently.
            if (!"BucketAlreadyOwnedByYou".equals(errorCode(e))) throw e;
        }
    }

    private String errorCode(S3Exception e) {
        return e.awsErrorDetails() == null ? null : e.awsErrorDetails().errorCode();
    }

    private AppException unavailable(RuntimeException cause) {
        log.error("Consultation file storage unavailable in bucket {}", bucket, cause);
        return new AppException(ErrorCode.FILE_STORAGE_UNAVAILABLE);
    }

    public byte[] download(String key) {
        // Limit reads even if an object was replaced outside the application.
        try (var stream = s3.getObject(GetObjectRequest.builder().bucket(bucket).key(key).build())) {
            byte[] encrypted = stream.readNBytes(MAX_BYTES + 30);
            if (encrypted.length > MAX_BYTES + 29) throw new IllegalStateException("Attachment exceeds size limit");
            return cipher.decrypt(encrypted, key);
        } catch (java.io.IOException | software.amazon.awssdk.core.exception.SdkException e) {
            throw unavailable(new IllegalStateException("Unable to read consultation attachment", e));
        }
    }

    public void markAttached(String messageId) {
        try {
            pending.deleteById(messageId);
        } catch (RuntimeException e) {
            // The message is already durable; scheduled reconciliation will retain its file.
            log.warn("Could not clear pending consultation attachment {}", messageId, e);
        }
    }

    /** Both success and failure are reconciled against Mongo, including ambiguous write failures. */
    @Scheduled(fixedDelayString = "${app.chat.attachments.cleanup-delay-ms:3600000}")
    public void cleanupAbandonedUploads() {
        for (var item : pending.findTop100ByCreatedAtBeforeOrderByCreatedAtAsc(Instant.now().minus(Duration.ofHours(24)))) {
            try {
                boolean attached = messages.existsByAttachmentUrl(item.objectKey());
                if (!attached) s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(item.objectKey()).build());
                pending.deleteById(item.id());
            } catch (RuntimeException e) {
                log.warn("Could not reconcile consultation attachment {}", item.id(), e);
            }
        }
    }
}
