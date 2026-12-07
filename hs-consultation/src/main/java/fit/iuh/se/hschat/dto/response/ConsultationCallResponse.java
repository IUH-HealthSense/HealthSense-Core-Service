package fit.iuh.se.hschat.dto.response;

import fit.iuh.se.hschat.entity.ConsultationCall;
import fit.iuh.se.hschat.entity.enums.ConsultationCallStatus;
import java.time.Instant;
import java.util.UUID;

public record ConsultationCallResponse(UUID id, String sessionId, String callerId, String calleeId,
        ConsultationCallStatus status, Instant createdAt, Instant ringingExpiresAt, Instant acceptedAt,
        Instant startedAt, Instant endedAt, String endReason, long durationSeconds) {
    public static ConsultationCallResponse from(ConsultationCall call) {
        return new ConsultationCallResponse(call.getId(), call.getSessionId().toString(), call.getCallerId().toString(),
                call.getCalleeId().toString(), call.getStatus(), call.getCreatedAt(), call.getRingingExpiresAt(),
                call.getAcceptedAt(), call.getStartedAt(), call.getEndedAt(), call.getEndReason(), call.durationSeconds());
    }
}
