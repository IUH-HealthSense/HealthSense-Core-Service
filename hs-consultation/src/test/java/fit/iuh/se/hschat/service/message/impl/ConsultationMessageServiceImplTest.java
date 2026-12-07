package fit.iuh.se.hschat.service.message.impl;

import fit.iuh.se.hschat.dto.request.SendConsultationMessageRequest;
import fit.iuh.se.hschat.entity.ConsultationMessage;
import fit.iuh.se.hschat.entity.ConsultationParticipant;
import fit.iuh.se.hschat.entity.ConsultationSession;
import fit.iuh.se.hschat.entity.enums.ConsultationMessageType;
import fit.iuh.se.hschat.entity.enums.ConsultationParticipantRole;
import fit.iuh.se.hschat.entity.enums.ConsultationStatus;
import fit.iuh.se.hschat.mapper.ConsultationMapper;
import fit.iuh.se.hschat.repository.ConsultationMessageRepository;
import fit.iuh.se.hschat.repository.ConsultationParticipantRepository;
import fit.iuh.se.hschat.repository.ConsultationSessionRepository;
import fit.iuh.se.hschat.service.message.SupportHoursPolicy;
import fit.iuh.se.hsshared.advice.entity.AppException;
import fit.iuh.se.hsuser.entity.UserAccount;
import fit.iuh.se.hsuser.entity.enums.AccountStatus;
import fit.iuh.se.hsuser.repository.UserAccountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConsultationMessageServiceImplTest {

    @Mock
    ConsultationMessageRepository messageRepository;
    @Mock
    ConsultationSessionRepository sessionRepository;
    @Mock
    ConsultationParticipantRepository participantRepository;
    @Mock
    ConsultationMapper mapper;
    @Mock
    SupportHoursPolicy supportHoursPolicy;
    @Mock
    UserAccountRepository userAccountRepository;
    @Mock
    fit.iuh.se.hsoperations.event.OperationalEventPublisher OperationalEventPublisher;
    @Mock
    fit.iuh.se.hschat.service.message.ChatAttachmentStorage attachmentStorage;

    ConsultationMessageServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ConsultationMessageServiceImpl(
                messageRepository,
                sessionRepository,
                participantRepository,
                mapper,
                supportHoursPolicy,
                userAccountRepository,
                OperationalEventPublisher,
                attachmentStorage
        );
        lenient().when(userAccountRepository.findById(anyLong())).thenAnswer(invocation ->
                java.util.Optional.of(UserAccount.builder()
                        .id(invocation.getArgument(0)).status(AccountStatus.ACTIVE).build()));
    }

    @Test
    void disabledParticipantCannotSendButHistoryRemainsUntouched() {
        ConsultationSession session = ConsultationSession.builder().id(100L)
                .status(ConsultationStatus.ACTIVE).endsAt(Instant.now().plusSeconds(3600)).build();
        ConsultationParticipant participant = ConsultationParticipant.builder()
                .sessionId(100L).userId(1L).active(true).build();
        when(sessionRepository.findById(100L)).thenReturn(java.util.Optional.of(session));
        when(participantRepository.findBySessionIdAndUserIdAndActiveTrue(100L, 1L))
                .thenReturn(java.util.Optional.of(participant));
        when(userAccountRepository.findById(1L)).thenReturn(java.util.Optional.of(
                UserAccount.builder().id(1L).status(AccountStatus.INACTIVE).build()));

        assertThrows(AppException.class, () -> service.sendMessage(
                1L, 100L, new SendConsultationMessageRequest()));

        verify(messageRepository, never()).delete(any());
        verify(messageRepository, never()).save(any());
    }

    @Test
    void scheduledSessionDoesNotAllowMessageRead() {
        when(sessionRepository.findById(100L)).thenReturn(Optional.of(session(ConsultationStatus.SCHEDULED)));

        assertThrows(AppException.class, () -> service.getMessages(1L, 100L, PageRequest.of(0, 10)));
        verify(messageRepository, never()).findBySessionIdAndActiveTrueOrderByCreatedAtDesc(anyLong(), any());
    }

    @Test
    void completedSessionAllowsReadOnlyMessages() {
        when(sessionRepository.findById(100L)).thenReturn(Optional.of(session(ConsultationStatus.COMPLETED)));
        when(participantRepository.existsBySessionIdAndUserIdAndActiveTrue(100L, 1L)).thenReturn(true);
        when(messageRepository.findBySessionIdAndActiveTrueOrderByCreatedAtDesc(eq(100L), any())).thenReturn(List.of());

        service.getMessages(1L, 100L, PageRequest.of(0, 10));

        verify(messageRepository).findBySessionIdAndActiveTrueOrderByCreatedAtDesc(eq(100L), any());
    }

    @Test
    void completedSessionRejectsSending() {
        when(sessionRepository.findById(100L)).thenReturn(Optional.of(session(ConsultationStatus.COMPLETED)));

        assertThrows(AppException.class, () -> service.sendMessage(1L, 100L, textRequest()));
        verify(messageRepository, never()).save(any());
    }

    @Test
    void memberOutsideSupportHoursCannotSend() {
        ConsultationSession session = session(ConsultationStatus.ACTIVE);
        ConsultationParticipant participant = participant(1L, ConsultationParticipantRole.MEMBER);
        when(sessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(participantRepository.findBySessionIdAndUserIdAndActiveTrue(100L, 1L)).thenReturn(Optional.of(participant));
        when(supportHoursPolicy.canSendNow(session, ConsultationParticipantRole.MEMBER)).thenReturn(false);

        assertThrows(AppException.class, () -> service.sendMessage(1L, 100L, textRequest()));
        verify(messageRepository, never()).save(any());
    }

    @Test
    void doctorOutsideSupportHoursCanSendWhileActive() {
        ConsultationSession session = session(ConsultationStatus.ACTIVE);
        ConsultationParticipant participant = participant(2L, ConsultationParticipantRole.DOCTOR);
        when(sessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(participantRepository.findBySessionIdAndUserIdAndActiveTrue(100L, 2L)).thenReturn(Optional.of(participant));
        when(supportHoursPolicy.canSendNow(session, ConsultationParticipantRole.DOCTOR)).thenReturn(true);
        when(messageRepository.save(any(ConsultationMessage.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.sendMessage(2L, 100L, textRequest());

        verify(messageRepository).save(any(ConsultationMessage.class));
        verify(sessionRepository).save(session);
    }

    @Test
    void unauthorizedUploadNeverTouchesObjectStorage() {
        when(sessionRepository.findById(100L)).thenReturn(Optional.of(session(ConsultationStatus.ACTIVE)));
        when(participantRepository.findBySessionIdAndUserIdAndActiveTrue(100L, 9L)).thenReturn(Optional.empty());
        assertThrows(AppException.class, () -> service.sendAttachment(9L, 100L, "a.pdf", "%PDF-1".getBytes(), "", "client-id"));
        verifyNoInteractions(attachmentStorage);
    }

    @Test
    void completedSessionRejectsUploadsButAllowsParticipantDownload() {
        when(sessionRepository.findById(100L)).thenReturn(Optional.of(session(ConsultationStatus.COMPLETED)));
        assertThrows(AppException.class, () -> service.sendAttachment(1L, 100L, "a.pdf", "%PDF-1".getBytes(), "", "client-id"));
        when(participantRepository.existsBySessionIdAndUserIdAndActiveTrue(100L, 1L)).thenReturn(true);
        when(messageRepository.findById("m1")).thenReturn(Optional.of(ConsultationMessage.builder()
                .id("m1").sessionId(100L).active(true).attachmentUrl("sessions/100/messages/m1/random.enc")
                .attachmentName("a.pdf").attachmentContentType("application/pdf").build()));
        when(attachmentStorage.download("sessions/100/messages/m1/random.enc")).thenReturn(new byte[]{1, 2});
        var result = service.downloadAttachment(1L, 100L, "m1");
        assertArrayEquals(new byte[]{1, 2}, result.bytes());
        assertEquals("a.pdf", result.name());
    }

    @Test
    void downloadsRejectNonParticipantsWrongSessionInactiveMessageAndForeignObjectKeys() {
        when(sessionRepository.findById(100L)).thenReturn(Optional.of(session(ConsultationStatus.ACTIVE)));
        assertThrows(AppException.class, () -> service.downloadAttachment(1L, 100L, "m1"));
        verify(messageRepository, never()).findById(any());
        when(participantRepository.existsBySessionIdAndUserIdAndActiveTrue(100L, 1L)).thenReturn(true);
        ConsultationMessage message = ConsultationMessage.builder().id("m1").sessionId(200L)
                .active(true).attachmentUrl("sessions/100/messages/m1/a.enc").build();
        when(messageRepository.findById("m1")).thenReturn(Optional.of(message));
        assertThrows(AppException.class, () -> service.downloadAttachment(1L, 100L, "m1"));
        message.setSessionId(100L);
        message.setActive(false);
        assertThrows(AppException.class, () -> service.downloadAttachment(1L, 100L, "m1"));
        message.setActive(true);
        message.setAttachmentUrl("sessions/200/messages/m2/a.enc");
        assertThrows(AppException.class, () -> service.downloadAttachment(1L, 100L, "m1"));
        verifyNoInteractions(attachmentStorage);
    }

    @Test
    void downloadsAllowFlatSessionPrefixForNewFiles() {
        when(sessionRepository.findById(100L)).thenReturn(Optional.of(session(ConsultationStatus.COMPLETED)));
        when(participantRepository.existsBySessionIdAndUserIdAndActiveTrue(100L, 1L)).thenReturn(true);
        String key = "sessions/100/result_20261207_201530_123.png.enc";
        when(messageRepository.findById("m1")).thenReturn(Optional.of(ConsultationMessage.builder()
                .id("m1").sessionId(100L).active(true).attachmentUrl(key)
                .attachmentName("result.png").attachmentContentType("image/png").build()));
        when(attachmentStorage.download(key)).thenReturn(new byte[]{1});
        assertArrayEquals(new byte[]{1}, service.downloadAttachment(1L, 100L, "m1").bytes());
    }

    @Test
    void attachmentUploadSavesServerMetadataAndRetryDoesNotReupload() {
        ConsultationSession session = session(ConsultationStatus.ACTIVE);
        when(sessionRepository.findById(100L)).thenReturn(Optional.of(session));
        var participant = participant(1L, ConsultationParticipantRole.MEMBER);
        when(participantRepository.findBySessionIdAndUserIdAndActiveTrue(100L, 1L)).thenReturn(Optional.of(participant));
        when(supportHoursPolicy.canSendNow(session, ConsultationParticipantRole.MEMBER)).thenReturn(true);
        byte[] file = "%PDF-1.7 result".getBytes();
        when(attachmentStorage.upload(eq(100L), anyString(), eq("result.pdf"), eq(file)))
                .thenAnswer(invocation -> "sessions/100/messages/" + invocation.getArgument(1) + "/uuid.enc");
        when(messageRepository.save(any(ConsultationMessage.class))).thenAnswer(invocation -> invocation.getArgument(0));
        service.sendAttachment(1L, 100L, "C:\\result.pdf", file, "Kết quả", "retry-id");
        var saved = org.mockito.ArgumentCaptor.forClass(ConsultationMessage.class);
        verify(messageRepository).save(saved.capture());
        var message = saved.getValue();
        assertEquals("result.pdf", message.getAttachmentName());
        assertEquals("application/pdf", message.getAttachmentContentType());
        assertEquals((long) file.length, message.getAttachmentSize());
        assertEquals(ConsultationMessageType.FILE, message.getType());
        assertTrue(message.getAttachmentUrl().contains(message.getId()));
        when(messageRepository.findBySessionIdAndSenderIdAndClientMessageId(100L, 1L, "retry-id"))
                .thenReturn(Optional.of(message));
        service.sendAttachment(1L, 100L, "result.pdf", file, "Kết quả", "retry-id");
        verify(attachmentStorage, times(1)).upload(eq(100L), anyString(), eq("result.pdf"), eq(file));
    }

    @Test
    void jsonAttachmentsAndClientSystemMessagesCannotBypassUploadPolicy() {
        ConsultationSession session = session(ConsultationStatus.ACTIVE);
        when(sessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(participantRepository.findBySessionIdAndUserIdAndActiveTrue(100L, 1L))
                .thenReturn(Optional.of(participant(1L, ConsultationParticipantRole.MEMBER)));
        var request = textRequest();
        request.setAttachmentUrl("https://arbitrary.example/file");
        assertThrows(AppException.class, () -> service.sendMessage(1L, 100L, request));
        request.setAttachmentUrl(null);
        request.setType(ConsultationMessageType.SYSTEM);
        assertThrows(AppException.class, () -> service.sendMessage(1L, 100L, request));
        verifyNoInteractions(attachmentStorage);
        verify(messageRepository, never()).save(any());
    }

    private ConsultationSession session(ConsultationStatus status) {
        return ConsultationSession.builder()
                .id(100L)
                .memberId(1L)
                .doctorId(2L)
                .status(status)
                .startedAt(Instant.now().minusSeconds(60))
                .endsAt(Instant.now().plusSeconds(3600))
                .supportEndsAt(Instant.now().plusSeconds(3600))
                .build();
    }

    private ConsultationParticipant participant(Long userId, ConsultationParticipantRole role) {
        return ConsultationParticipant.builder()
                .sessionId(100L)
                .userId(userId)
                .role(role)
                .active(true)
                .build();
    }

    private SendConsultationMessageRequest textRequest() {
        SendConsultationMessageRequest request = new SendConsultationMessageRequest();
        request.setType(ConsultationMessageType.TEXT);
        request.setContent("Hello");
        return request;
    }
}
