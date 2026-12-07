package fit.iuh.se.hschat.service.message.impl;

import fit.iuh.se.hschat.dto.request.MarkConsultationReadRequest;
import fit.iuh.se.hschat.dto.request.SendConsultationMessageRequest;
import fit.iuh.se.hschat.dto.response.ConsultationMessageResponse;
import fit.iuh.se.hschat.dto.response.ConsultationParticipantResponse;
import fit.iuh.se.hschat.entity.ConsultationMessage;
import fit.iuh.se.hschat.entity.ConsultationParticipant;
import fit.iuh.se.hschat.entity.ConsultationSession;
import fit.iuh.se.hschat.entity.enums.ConsultationMessageType;
import fit.iuh.se.hschat.entity.enums.ConsultationStatus;
import fit.iuh.se.hschat.mapper.ConsultationMapper;
import fit.iuh.se.hschat.repository.ConsultationMessageRepository;
import fit.iuh.se.hschat.repository.ConsultationParticipantRepository;
import fit.iuh.se.hschat.repository.ConsultationSessionRepository;
import fit.iuh.se.hschat.service.message.ConsultationMessageService;
import fit.iuh.se.hschat.service.message.SupportHoursPolicy;
import fit.iuh.se.hschat.service.message.ChatAttachmentStorage;
import fit.iuh.se.hschat.service.message.ChatAttachmentPolicy;
import fit.iuh.se.hsoperations.dto.command.NotificationIntent;
import fit.iuh.se.hsoperations.dto.command.OperationalEventCommand;
import fit.iuh.se.hsoperations.entity.enums.BusinessActorType;
import fit.iuh.se.hsoperations.entity.enums.BusinessDomainType;
import fit.iuh.se.hsoperations.entity.enums.BusinessEventType;
import fit.iuh.se.hsoperations.entity.enums.NotificationType;
import fit.iuh.se.hsoperations.event.OperationalEventPublisher;
import fit.iuh.se.hsshared.advice.entity.AppException;
import fit.iuh.se.hsshared.advice.entity.enums.ErrorCode;
import fit.iuh.se.hsshared.dto.response.PageResponse;
import fit.iuh.se.hsuser.entity.enums.AccountStatus;
import fit.iuh.se.hsuser.entity.enums.UserRole;
import fit.iuh.se.hsuser.repository.UserAccountRepository;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class ConsultationMessageServiceImpl implements ConsultationMessageService {

    ConsultationMessageRepository messageRepository;
    ConsultationSessionRepository sessionRepository;
    ConsultationParticipantRepository participantRepository;
    ConsultationMapper mapper;
    SupportHoursPolicy supportHoursPolicy;
    UserAccountRepository userAccountRepository;
    OperationalEventPublisher OperationalEventPublisher;
    ChatAttachmentStorage attachmentStorage;

    @Override
    @Transactional
    public ConsultationMessageResponse sendMessage(Long senderId, Long sessionId, SendConsultationMessageRequest request) {
        ConsultationSession session = getSessionForSending(sessionId);
        ConsultationParticipant participant = getActiveParticipant(sessionId, senderId);
        requireActiveAccount(senderId);
        validateMessagePayload(request);
        validateSupportHours(session, participant);

        if (request.getClientMessageId() != null) {
            return messageRepository
                    .findBySessionIdAndSenderIdAndClientMessageId(sessionId, senderId, request.getClientMessageId())
                    .map(mapper::toMessageResponse)
                    .orElseGet(() -> createMessage(session, participant, request));
        }

        return createMessage(session, participant, request);
    }

    @Override
    @Transactional
    public ConsultationMessageResponse sendAttachment(Long senderId, Long sessionId, String name, byte[] file,
            String content, String clientMessageId) {
        ConsultationSession session = getSessionForSending(sessionId);
        ConsultationParticipant participant = getActiveParticipant(sessionId, senderId);
        requireActiveAccount(senderId);
        validateSupportHours(session, participant);
        if ((content != null && content.length() > 4000) || clientMessageId == null
                || clientMessageId.isBlank() || clientMessageId.length() > 100)
            throw new AppException(ErrorCode.INVALID_PARAMETER);
        String safeName = ChatAttachmentPolicy.safeName(name);
        String contentType = ChatAttachmentPolicy.contentType(safeName, file);
        var existing = messageRepository.findBySessionIdAndSenderIdAndClientMessageId(sessionId, senderId, clientMessageId);
        if (existing.isPresent()) return mapper.toMessageResponse(existing.get());

        String messageId = new org.bson.types.ObjectId().toHexString();
        String key = attachmentStorage.upload(sessionId, messageId, safeName, file);
        SendConsultationMessageRequest request = new SendConsultationMessageRequest();
        request.setType(contentType.startsWith("image/") ? ConsultationMessageType.IMAGE : ConsultationMessageType.FILE);
        request.setContent(content);
        request.setClientMessageId(clientMessageId);
        request.setAttachmentUrl(key);
        request.setAttachmentName(safeName);
        request.setAttachmentSize((long) file.length);
        request.setAttachmentContentType(contentType);
        return createMessage(session, participant, request, messageId);
    }

    @Override
    public AttachmentDownload downloadAttachment(Long userId, Long sessionId, String messageId) {
        requireActiveAccount(userId);
        ensureCanAccessSession(sessionId, userId);
        ConsultationMessage message = messageRepository.findById(messageId)
                .filter(item -> sessionId.equals(item.getSessionId()) && Boolean.TRUE.equals(item.getActive()))
                .orElseThrow(() -> new AppException(ErrorCode.CONSULTATION_MESSAGE_NOT_FOUND));
        String key = message.getAttachmentUrl();
        String sessionPrefix = "sessions/" + sessionId + "/";
        boolean validKey = key != null && key.startsWith(sessionPrefix) && key.endsWith(".enc")
                && (!key.substring(sessionPrefix.length()).contains("/")
                    || key.startsWith(sessionPrefix + "messages/" + messageId + "/"));
        if (!validKey)
            throw new AppException(ErrorCode.CONSULTATION_MESSAGE_NOT_FOUND);
        return new AttachmentDownload(attachmentStorage.download(key), message.getAttachmentName(), message.getAttachmentContentType());
    }

    @Override
    public PageResponse<ConsultationMessageResponse> getMessages(Long userId, Long sessionId, Pageable pageable) {
        ensureCanAccessSession(sessionId, userId);

        List<ConsultationMessageResponse> messages = messageRepository
                .findBySessionIdAndActiveTrueOrderByCreatedAtDesc(sessionId, pageable)
                .stream()
                .map(mapper::toMessageResponse)
                .toList();

        return new PageResponse<>(new PageImpl<>(messages, pageable, messages.size()));
    }

    @Override
    public PageResponse<ConsultationMessageResponse> getMessagesBefore(
            Long userId,
            Long sessionId,
            String beforeMessageId,
            Pageable pageable
    ) {
        ensureCanAccessSession(sessionId, userId);

        ConsultationMessage beforeMessage = messageRepository.findById(beforeMessageId)
                .orElseThrow(() -> new AppException(ErrorCode.CONSULTATION_MESSAGE_NOT_FOUND));

        if (!beforeMessage.getSessionId().equals(sessionId))
            throw new AppException(ErrorCode.CONSULTATION_MESSAGE_NOT_FOUND);

        List<ConsultationMessageResponse> messages = messageRepository
                .findBySessionIdAndActiveTrueAndCreatedAtBeforeOrderByCreatedAtDesc(
                        sessionId,
                        beforeMessage.getCreatedAt(),
                        pageable
                )
                .stream()
                .map(mapper::toMessageResponse)
                .toList();

        return new PageResponse<>(new PageImpl<>(messages, pageable, messages.size()));
    }

    @Override
    @Transactional
    public ConsultationParticipantResponse markAsRead(
            Long userId,
            Long sessionId,
            MarkConsultationReadRequest request
    ) {
        ConsultationParticipant participant = getActiveParticipant(sessionId, userId);

        ConsultationMessage message = messageRepository.findById(request.getLastReadMessageId())
                .orElseThrow(() -> new AppException(ErrorCode.CONSULTATION_MESSAGE_NOT_FOUND));

        if (!message.getSessionId().equals(sessionId))
            throw new AppException(ErrorCode.CONSULTATION_MESSAGE_NOT_FOUND);

        participant.setLastReadMessageId(message.getId());
        participant.setLastReadAt(message.getCreatedAt());
        participant = participantRepository.save(participant);

        return mapper.toParticipantResponse(participant);
    }

    private ConsultationMessageResponse createMessage(
            ConsultationSession session,
            ConsultationParticipant participant,
            SendConsultationMessageRequest request
    ) {
        return createMessage(session, participant, request, null);
    }

    private ConsultationMessageResponse createMessage(ConsultationSession session, ConsultationParticipant participant,
            SendConsultationMessageRequest request, String messageId) {
        Instant now = Instant.now();
        ConsultationMessage message = ConsultationMessage.builder()
                .id(messageId)
                .sessionId(session.getId())
                .senderId(participant.getUserId())
                .senderRole(participant.getRole())
                .type(request.getType())
                .content(request.getContent())
                .attachmentUrl(request.getAttachmentUrl())
                .attachmentName(request.getAttachmentName())
                .attachmentSize(request.getAttachmentSize())
                .attachmentContentType(request.getAttachmentContentType())
                .clientMessageId(request.getClientMessageId())
                .active(true)
                .createdAt(now)
                .updatedAt(now)
                .build();

        message = messageRepository.save(message);
        if (messageId != null) attachmentStorage.markAttached(message.getId());

        session.setLastMessageId(message.getId());
        session.setLastMessagePreview(buildPreview(message));
        session.setLastMessageAt(message.getCreatedAt());
        sessionRepository.save(session);

        Long recipientId = participant.getRole() == fit.iuh.se.hschat.entity.enums.ConsultationParticipantRole.MEMBER
                ? session.getDoctorId() : session.getMemberId();
        UserRole senderRole = participant.getRole() == fit.iuh.se.hschat.entity.enums.ConsultationParticipantRole.MEMBER
                ? UserRole.MEMBER : UserRole.DOCTOR;
        String key = "message:" + message.getId() + ":sent";
        OperationalEventPublisher.record(OperationalEventCommand.builder()
                .domainType(BusinessDomainType.SESSION).domainId(session.getId()).eventType(BusinessEventType.MESSAGE_SENT)
                .actorType(BusinessActorType.USER).actorUserId(participant.getUserId()).actorRole(senderRole.name())
                .sessionId(session.getId()).memberId(session.getMemberId()).doctorId(session.getDoctorId())
                .metadata(java.util.Map.of("messageType", message.getType().name())).occurredAt(message.getCreatedAt())
                .idempotencyKey(key).notifications(List.of(new NotificationIntent(recipientId,
                        NotificationType.NEW_MESSAGE, "New care message",
                        "You have a new message in an active care episode.", BusinessDomainType.SESSION,
                        session.getId(), key + ":recipient"))).build());

        return mapper.toMessageResponse(message);
    }

    private ConsultationSession getSessionForSending(Long sessionId) {
        ConsultationSession session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new AppException(ErrorCode.CONSULTATION_NOT_FOUND));

        if (session.getStatus() != ConsultationStatus.ACTIVE)
            throw new AppException(ErrorCode.CONSULTATION_NOT_ACTIVE);

        Instant supportEndsAt = session.getSupportEndsAt() == null ? session.getEndsAt() : session.getSupportEndsAt();
        if (session.getFlowType() != fit.iuh.se.hschat.entity.enums.ConsultationFlowType.QUEUE_DISPATCH_V1
                && supportEndsAt != null && supportEndsAt.isBefore(Instant.now()))
            throw new AppException(ErrorCode.CONSULTATION_NOT_ACTIVE);

        return session;
    }

    private void ensureCanAccessSession(Long sessionId, Long userId) {
        ConsultationSession session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new AppException(ErrorCode.CONSULTATION_NOT_FOUND));
        boolean retainedEpisode = session.getStatus() == ConsultationStatus.ACTIVE
                || session.getStatus() == ConsultationStatus.COMPLETED
                || (session.getStatus() == ConsultationStatus.CANCELLED && session.getActivatedAt() != null);
        if (!retainedEpisode)
            throw new AppException(ErrorCode.CONSULTATION_NOT_ACTIVE);

        if (!participantRepository.existsBySessionIdAndUserIdAndActiveTrue(sessionId, userId))
            throw new AppException(ErrorCode.CONSULTATION_ACCESS_DENIED);
    }

    private ConsultationParticipant getActiveParticipant(Long sessionId, Long userId) {
        return participantRepository.findBySessionIdAndUserIdAndActiveTrue(sessionId, userId)
                .orElseThrow(() -> new AppException(ErrorCode.CONSULTATION_ACCESS_DENIED));
    }

    private void validateMessagePayload(SendConsultationMessageRequest request) {
        // Attachments must go through the authenticated encryption/upload endpoint.
        if (request.getType() != ConsultationMessageType.TEXT || !isBlank(request.getAttachmentUrl())
                || request.getAttachmentName() != null || request.getAttachmentSize() != null
                || request.getAttachmentContentType() != null)
            throw AppException.of(ErrorCode.INVALID_PARAMETER, "detail.chat-file-upload-required");
        if (request.getType() == ConsultationMessageType.TEXT && isBlank(request.getContent())) {
            throw AppException.of(ErrorCode.INVALID_PARAMETER, "detail.message-text-required");
        }

        if ((request.getType() == ConsultationMessageType.IMAGE || request.getType() == ConsultationMessageType.FILE)
                && isBlank(request.getAttachmentUrl())) {
            throw AppException.of(ErrorCode.INVALID_PARAMETER, "detail.attachment-url-required");
        }
    }

    private void requireActiveAccount(Long userId) {
        boolean active = userAccountRepository.findById(userId)
                .filter(account -> account.getStatus() == AccountStatus.ACTIVE)
                .isPresent();
        if (!active)
            throw new AppException(ErrorCode.ACCOUNT_DISABLED);
    }

    private void validateSupportHours(ConsultationSession session, ConsultationParticipant participant) {
        if (!supportHoursPolicy.canSendNow(session, participant.getRole()))
            throw AppException.of(ErrorCode.CONSULTATION_NOT_ACTIVE, "detail.outside-support-hours");
    }

    private String buildPreview(ConsultationMessage message) {
        if (message.getType() == ConsultationMessageType.TEXT && message.getContent() != null) {
            return message.getContent().length() > 120
                    ? message.getContent().substring(0, 120)
                    : message.getContent();
        }

        return switch (message.getType()) {
            case IMAGE -> "[Image]";
            case FILE -> "[File]";
            case SYSTEM -> message.getContent();
            default -> "";
        };
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
