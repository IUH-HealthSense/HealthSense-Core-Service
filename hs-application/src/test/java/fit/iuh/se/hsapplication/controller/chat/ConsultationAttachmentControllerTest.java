package fit.iuh.se.hsapplication.controller.chat;

import fit.iuh.se.hsapplication.dto.auth.UserAuthentication;
import fit.iuh.se.hsapplication.realtime.WebSocketRealtimePublisher;
import fit.iuh.se.hschat.dto.response.ConsultationMessageResponse;
import fit.iuh.se.hschat.service.message.ConsultationMessageService;
import fit.iuh.se.hsshared.advice.entity.AppException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ConsultationAttachmentControllerTest {
    private final ConsultationMessageService service = mock(ConsultationMessageService.class);
    private final WebSocketRealtimePublisher realtime = mock(WebSocketRealtimePublisher.class);
    private final ConsultationMessageController controller = new ConsultationMessageController(service, realtime);
    private final UserAuthentication user = UserAuthentication.builder().userId(10L).build();

    @Test
    void multipartSendUsesAuthenticatedActorAndPublishesMessage() throws Exception {
        ReflectionTestUtils.setField(controller, "topicPrefix", "/topic");
        byte[] bytes = "%PDF-1.7".getBytes();
        var response = new ConsultationMessageResponse();
        when(service.sendAttachment(10L, 50L, "result.pdf", bytes, "caption", "client-id")).thenReturn(response);
        assertSame(response, controller.sendAttachment(user, 50L,
                new MockMultipartFile("file", "result.pdf", "application/pdf", bytes), "caption", "client-id").getData());
        verify(realtime).publish(eq("/topic/consultation-sessions/50"), any());
    }

    @Test
    void emptyUploadNeverCallsServiceOrRealtime() {
        assertThrows(AppException.class, () -> controller.sendAttachment(user, 50L,
                new MockMultipartFile("file", new byte[0]), "", "client-id"));
        verifyNoInteractions(service, realtime);
    }

    @Test
    void downloadReturnsNoStoreAndSafeAttachmentHeaders() {
        byte[] bytes = "%PDF-1.7".getBytes();
        when(service.downloadAttachment(10L, 50L, "message-id"))
                .thenReturn(new ConsultationMessageService.AttachmentDownload(bytes, "kết quả.pdf", "application/pdf"));
        var response = controller.downloadAttachment(user, 50L, "message-id");
        assertArrayEquals(bytes, response.getBody());
        assertEquals("no-store, private", response.getHeaders().getCacheControl());
        assertEquals("nosniff", response.getHeaders().getFirst("X-Content-Type-Options"));
        assertTrue(response.getHeaders().getFirst("Content-Disposition").startsWith("attachment;"));
        assertEquals("application/pdf", response.getHeaders().getContentType().toString());
    }
}
