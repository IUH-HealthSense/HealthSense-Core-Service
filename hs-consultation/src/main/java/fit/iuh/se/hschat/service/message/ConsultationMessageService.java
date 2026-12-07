package fit.iuh.se.hschat.service.message;

import fit.iuh.se.hschat.dto.request.MarkConsultationReadRequest;
import fit.iuh.se.hschat.dto.request.SendConsultationMessageRequest;
import fit.iuh.se.hschat.dto.response.ConsultationMessageResponse;
import fit.iuh.se.hschat.dto.response.ConsultationParticipantResponse;
import fit.iuh.se.hsshared.dto.response.PageResponse;
import org.springframework.data.domain.Pageable;

public interface ConsultationMessageService {

    ConsultationMessageResponse sendMessage(Long senderId, Long sessionId, SendConsultationMessageRequest request);

    ConsultationMessageResponse sendAttachment(Long senderId, Long sessionId, String name, byte[] file,
            String content, String clientMessageId);

    AttachmentDownload downloadAttachment(Long userId, Long sessionId, String messageId);

    record AttachmentDownload(byte[] bytes, String name, String contentType) {}

    PageResponse<ConsultationMessageResponse> getMessages(Long userId, Long sessionId, Pageable pageable);

    PageResponse<ConsultationMessageResponse> getMessagesBefore(
            Long userId,
            Long sessionId,
            String beforeMessageId,
            Pageable pageable
    );

    ConsultationParticipantResponse markAsRead(
            Long userId,
            Long sessionId,
            MarkConsultationReadRequest request
    );
}
