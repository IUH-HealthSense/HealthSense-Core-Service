package fit.iuh.se.hschat.service.call;

import fit.iuh.se.hschat.dto.response.ConsultationCallResponse;
import fit.iuh.se.hschat.entity.*;
import fit.iuh.se.hschat.entity.enums.*;
import fit.iuh.se.hschat.mapper.ConsultationMapper;
import fit.iuh.se.hschat.repository.*;
import fit.iuh.se.hschat.service.message.SupportHoursPolicy;
import fit.iuh.se.hsshared.advice.entity.AppException;
import fit.iuh.se.hsshared.advice.entity.enums.ErrorCode;
import fit.iuh.se.hsuser.entity.enums.AccountStatus;
import fit.iuh.se.hsuser.repository.UserAccountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

@Service @RequiredArgsConstructor @Slf4j
public class ConsultationCallService {
    public static final List<ConsultationCallStatus> LIVE = List.of(ConsultationCallStatus.RINGING,
            ConsultationCallStatus.CONNECTING, ConsultationCallStatus.ACTIVE);
    private final ConsultationCallRepository calls;
    private final ConsultationSessionRepository sessions;
    private final ConsultationParticipantRepository participants;
    private final UserAccountRepository accounts;
    private final SupportHoursPolicy supportHours;
    private final LiveKitGateway media;
    private final ConsultationMessageRepository messages;
    private final ConsultationMapper mapper;
    private final ApplicationEventPublisher events;

    @Transactional
    public ConsultationCallResponse start(Long userId, Long sessionId, UUID requestId) {
        media.requireConfigured();
        var session = session(sessionId);
        requireParticipant(session, userId);
        // Serialize call creation for both accounts, including calls in different consultations.
        for (Long id : java.util.stream.Stream.of(session.getMemberId(), session.getDoctorId()).sorted().toList()) {
            var account = accounts.findByIdForUpdate(id).orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
            if (account.getStatus() != AccountStatus.ACTIVE) throw new AppException(ErrorCode.ACCOUNT_DISABLED);
        }
        session = sessions.findByIdForUpdate(sessionId).orElseThrow(() -> new AppException(ErrorCode.CONSULTATION_NOT_FOUND));
        requireSending(session, userId);
        var previous = calls.findByCallerIdAndRequestId(userId, requestId);
        if (previous.isPresent()) {
            if (!sessionId.equals(previous.get().getSessionId())) throw new AppException(ErrorCode.INVALID_PARAMETER);
            return ConsultationCallResponse.from(previous.get());
        }
        Long recipient = userId.equals(session.getMemberId()) ? session.getDoctorId() : session.getMemberId();
        requireParticipant(session, recipient);
        if (!calls.findCurrent(userId, LIVE, PageRequest.of(0, 1)).isEmpty()
                || !calls.findCurrent(recipient, LIVE, PageRequest.of(0, 1)).isEmpty())
            throw new AppException(ErrorCode.CALL_BUSY);
        Instant now = Instant.now();
        var call = calls.save(ConsultationCall.builder().id(UUID.randomUUID()).sessionId(sessionId)
                .callerId(userId).calleeId(recipient).requestId(requestId).status(ConsultationCallStatus.RINGING)
                .createdAt(now).ringingExpiresAt(now.plusSeconds(30)).build());
        changed(call);
        return ConsultationCallResponse.from(call);
    }

    @Transactional(readOnly = true)
    public ConsultationCallResponse current(Long userId) {
        requireAccount(userId);
        return calls.findCurrent(userId, LIVE, PageRequest.of(0, 1)).stream()
                .findFirst().map(ConsultationCallResponse::from).orElse(null);
    }

    @Transactional
    public ConsultationCallResponse accept(Long userId, UUID id) {
        var call = actorCall(userId, id);
        if (!call.getCalleeId().equals(userId)) throw new AppException(ErrorCode.CONSULTATION_ACCESS_DENIED);
        reconcile(call);
        if (!call.getStatus().isLive()) return ConsultationCallResponse.from(call);
        requireSending(session(call.getSessionId()), userId);
        if (call.getStatus() == ConsultationCallStatus.RINGING) {
            call.setStatus(ConsultationCallStatus.CONNECTING);
            call.setAcceptedAt(Instant.now());
            changed(call);
        }
        return ConsultationCallResponse.from(call);
    }

    @Transactional
    public ConsultationCallResponse reject(Long userId, UUID id) {
        var call = actorCall(userId, id);
        if (!call.getCalleeId().equals(userId)) throw new AppException(ErrorCode.CONSULTATION_ACCESS_DENIED);
        reconcile(call);
        if (call.getStatus() == ConsultationCallStatus.RINGING) finish(call, ConsultationCallStatus.REJECTED, "DECLINED");
        else if (call.getStatus().isLive()) throw new AppException(ErrorCode.CALL_INVALID_STATE);
        return ConsultationCallResponse.from(call);
    }

    @Transactional
    public ConsultationCallResponse end(Long userId, UUID id) {
        var call = actorCall(userId, id);
        reconcile(call);
        if (call.getStatus().isLive()) {
            if (call.getStatus() == ConsultationCallStatus.RINGING && !call.getCallerId().equals(userId))
                throw new AppException(ErrorCode.CALL_INVALID_STATE);
            finish(call, call.getStatus() == ConsultationCallStatus.RINGING ? ConsultationCallStatus.CANCELLED
                    : ConsultationCallStatus.ENDED, "HANGUP");
        }
        return ConsultationCallResponse.from(call);
    }

    @Transactional
    public LiveKitGateway.JoinCredentials token(Long userId, UUID id, UUID clientId) {
        var call = actorCall(userId, id);
        requireSending(session(call.getSessionId()), userId);
        if (call.getStatus() != ConsultationCallStatus.CONNECTING && call.getStatus() != ConsultationCallStatus.ACTIVE)
            throw new AppException(ErrorCode.CALL_INVALID_STATE);
        Instant now = Instant.now();
        if (call.getStatus() == ConsultationCallStatus.CONNECTING && call.getAcceptedAt().plusSeconds(45).isBefore(now))
            throw new AppException(ErrorCode.CALL_INVALID_STATE);
        boolean caller = call.getCallerId().equals(userId);
        UUID owner = caller ? call.getCallerClientId() : call.getCalleeClientId();
        Instant seen = caller ? call.getCallerSeenAt() : call.getCalleeSeenAt();
        if (owner != null && !owner.equals(clientId) && seen != null && seen.plusSeconds(45).isAfter(now))
            throw new AppException(ErrorCode.CALL_DEVICE_BUSY);
        var credentials = media.join(call.roomName(), caller ? "caller" : "callee");
        if (caller) { call.setCallerClientId(clientId); call.setCallerSeenAt(now); }
        else { call.setCalleeClientId(clientId); call.setCalleeSeenAt(now); }
        return credentials;
    }

    @Transactional
    public ConsultationCallResponse heartbeat(Long userId, UUID id, UUID clientId) {
        var call = actorCall(userId, id);
        reconcile(call);
        if (!call.getStatus().isLive()) return ConsultationCallResponse.from(call);
        if (call.getStatus() == ConsultationCallStatus.RINGING) throw new AppException(ErrorCode.CALL_INVALID_STATE);
        boolean caller = call.getCallerId().equals(userId);
        if (!clientId.equals(caller ? call.getCallerClientId() : call.getCalleeClientId()))
            throw new AppException(ErrorCode.CALL_DEVICE_BUSY);
        Instant now = Instant.now();
        if (caller) { call.setCallerSeenAt(now); if (call.getCallerJoinedAt() == null) call.setCallerJoinedAt(now); }
        else { call.setCalleeSeenAt(now); if (call.getCalleeJoinedAt() == null) call.setCalleeJoinedAt(now); }
        if (call.getStartedAt() == null && call.getCallerJoinedAt() != null && call.getCalleeJoinedAt() != null) {
            call.setStartedAt(now);
            call.setStatus(ConsultationCallStatus.ACTIVE);
            changed(call);
        }
        return ConsultationCallResponse.from(call);
    }

    @Transactional
    public void maintain(UUID id) {
        var call = calls.findByIdForUpdate(id).orElse(null);
        if (call == null) return;
        reconcile(call);
        if (call.getStatus().isLive()) return;
        if (!call.isRoomClosed()) {
            try {
                if (call.getAcceptedAt() != null) media.close(call.roomName());
                call.setRoomClosed(true);
            } catch (RuntimeException e) { log.warn("Voice room cleanup will retry for call {}", id); }
        }
        if (!call.isMessageProjected()) {
            try { projectMessage(call); }
            catch (RuntimeException e) { log.warn("Voice history projection will retry for call {}", id, e); }
        }
    }

    private void reconcile(ConsultationCall call) {
        if (!call.getStatus().isLive()) return;
        var session = session(call.getSessionId());
        if (session.getStatus() != ConsultationStatus.ACTIVE) {
            finish(call, ConsultationCallStatus.ENDED, "SESSION_ENDED"); return;
        }
        for (Long id : List.of(call.getCallerId(), call.getCalleeId())) {
            if (accounts.findById(id).filter(a -> a.getStatus() == AccountStatus.ACTIVE).isEmpty()
                    || !participants.existsBySessionIdAndUserIdAndActiveTrue(call.getSessionId(), id)) {
                finish(call, ConsultationCallStatus.ENDED, "ACCESS_REVOKED"); return;
            }
        }
        Instant now = Instant.now();
        if (call.getStatus() == ConsultationCallStatus.RINGING && !call.getRingingExpiresAt().isAfter(now))
            finish(call, ConsultationCallStatus.MISSED, "NO_ANSWER");
        else if (call.getStatus() == ConsultationCallStatus.CONNECTING && call.getAcceptedAt().plusSeconds(45).isBefore(now))
            finish(call, ConsultationCallStatus.FAILED, "CONNECTION_FAILED");
        else if (call.getStatus() == ConsultationCallStatus.ACTIVE && (stale(call.getCallerSeenAt(), now) || stale(call.getCalleeSeenAt(), now)))
            finish(call, ConsultationCallStatus.ENDED, "CONNECTION_LOST");
    }

    private boolean stale(Instant seen, Instant now) { return seen == null || seen.plusSeconds(45).isBefore(now); }

    private void finish(ConsultationCall call, ConsultationCallStatus status, String reason) {
        call.setStatus(status); call.setEndedAt(Instant.now()); call.setEndReason(reason); changed(call);
    }

    private void changed(ConsultationCall call) { events.publishEvent(new CallChanged(ConsultationCallResponse.from(call))); }

    private ConsultationCall actorCall(Long userId, UUID id) {
        requireAccount(userId);
        var call = calls.findByIdForUpdate(id).orElseThrow(() -> new AppException(ErrorCode.CALL_NOT_FOUND));
        if (!userId.equals(call.getCallerId()) && !userId.equals(call.getCalleeId()))
            throw new AppException(ErrorCode.CONSULTATION_ACCESS_DENIED);
        requireParticipant(session(call.getSessionId()), userId);
        return call;
    }

    private ConsultationSession session(Long id) {
        return sessions.findById(id).orElseThrow(() -> new AppException(ErrorCode.CONSULTATION_NOT_FOUND));
    }

    private void requireAccount(Long id) {
        if (accounts.findById(id).filter(a -> a.getStatus() == AccountStatus.ACTIVE).isEmpty())
            throw new AppException(ErrorCode.ACCOUNT_DISABLED);
    }

    private void requireParticipant(ConsultationSession session, Long id) {
        if ((!id.equals(session.getMemberId()) && !id.equals(session.getDoctorId()))
                || !participants.existsBySessionIdAndUserIdAndActiveTrue(session.getId(), id))
            throw new AppException(ErrorCode.CONSULTATION_ACCESS_DENIED);
    }

    private void requireSending(ConsultationSession session, Long id) {
        requireParticipant(session, id);
        if (session.getStatus() != ConsultationStatus.ACTIVE || !supportHours.canSendNow(session,
                id.equals(session.getMemberId()) ? ConsultationParticipantRole.MEMBER : ConsultationParticipantRole.DOCTOR))
            throw new AppException(ErrorCode.CONSULTATION_NOT_ACTIVE);
    }

    private void projectMessage(ConsultationCall call) {
        String messageId = "call-" + call.getId();
        var message = messages.findById(messageId).orElseGet(() -> messages.save(ConsultationMessage.builder()
                .id(messageId).sessionId(call.getSessionId()).senderId(call.getCallerId())
                .senderRole(ConsultationParticipantRole.SYSTEM).type(ConsultationMessageType.SYSTEM)
                .content("Voice call: " + call.getStatus().name()).callId(call.getId().toString())
                .callStatus(call.getStatus().name()).callDurationSeconds(call.durationSeconds())
                .clientMessageId(messageId).active(true).createdAt(call.getEndedAt()).updatedAt(call.getEndedAt()).build()));
        var session = sessions.findByIdForUpdate(call.getSessionId()).orElseThrow();
        if (session.getLastMessageAt() == null || !session.getLastMessageAt().isAfter(call.getEndedAt())) {
            session.setLastMessageAt(call.getEndedAt()); session.setLastMessageId(messageId);
            session.setLastMessagePreview("[Voice call]");
        }
        call.setMessageProjected(true);
        events.publishEvent(new CallMessageProjected(mapper.toMessageResponse(message)));
    }
}
