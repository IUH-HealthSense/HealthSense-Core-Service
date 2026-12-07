package fit.iuh.se.hschat.service.call;

import fit.iuh.se.hschat.entity.*;
import fit.iuh.se.hschat.entity.enums.*;
import fit.iuh.se.hschat.mapper.ConsultationMapper;
import fit.iuh.se.hschat.repository.*;
import fit.iuh.se.hschat.service.message.SupportHoursPolicy;
import fit.iuh.se.hsshared.advice.entity.AppException;
import fit.iuh.se.hsshared.advice.entity.enums.ErrorCode;
import fit.iuh.se.hsuser.entity.UserAccount;
import fit.iuh.se.hsuser.entity.enums.AccountStatus;
import fit.iuh.se.hsuser.repository.UserAccountRepository;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

@ExtendWith(MockitoExtension.class)
class ConsultationCallServiceTest {
    @Mock ConsultationCallRepository calls;
    @Mock ConsultationSessionRepository sessions;
    @Mock ConsultationParticipantRepository participants;
    @Mock UserAccountRepository accounts;
    @Mock SupportHoursPolicy hours;
    @Mock LiveKitGateway media;
    @Mock ConsultationMessageRepository messages;
    @Mock ConsultationMapper mapper;
    @Mock ApplicationEventPublisher events;
    ConsultationCallService service;
    ConsultationSession session;

    @BeforeEach void setup() {
        service = new ConsultationCallService(calls, sessions, participants, accounts, hours, media, messages, mapper, events);
        session = ConsultationSession.builder().id(100L).memberId(1L).doctorId(2L)
                .status(ConsultationStatus.ACTIVE).endsAt(Instant.now().plusSeconds(900)).build();
        lenient().when(sessions.findById(100L)).thenReturn(Optional.of(session));
        lenient().when(sessions.findByIdForUpdate(100L)).thenReturn(Optional.of(session));
        lenient().when(accounts.findById(anyLong())).thenAnswer(i -> Optional.of(UserAccount.builder()
                .id(i.getArgument(0)).status(AccountStatus.ACTIVE).build()));
        lenient().when(accounts.findByIdForUpdate(anyLong())).thenAnswer(i -> Optional.of(UserAccount.builder()
                .id(i.getArgument(0)).status(AccountStatus.ACTIVE).build()));
        lenient().when(participants.existsBySessionIdAndUserIdAndActiveTrue(eq(100L), anyLong()))
                .thenAnswer(i -> List.of(1L, 2L).contains(i.getArgument(1)));
        lenient().when(hours.canSendNow(eq(session), any())).thenReturn(true);
        lenient().when(calls.save(any())).thenAnswer(i -> i.getArgument(0));
        lenient().when(messages.save(any(ConsultationMessage.class))).thenAnswer(i -> i.getArgument(0));
    }

    ConsultationCall call(ConsultationCallStatus status) {
        var call = ConsultationCall.builder().id(UUID.randomUUID()).sessionId(100L).callerId(1L).calleeId(2L)
                .requestId(UUID.randomUUID()).status(status).createdAt(Instant.now())
                .ringingExpiresAt(Instant.now().plusSeconds(30)).build();
        if (status != ConsultationCallStatus.RINGING) call.setAcceptedAt(Instant.now());
        when(calls.findByIdForUpdate(call.getId())).thenReturn(Optional.of(call));
        return call;
    }

    @Test void startsOnlyForParticipantsAndSerializesBothAccounts() {
        UUID request = UUID.randomUUID();
        var response = service.start(1L, 100L, request);
        assertEquals("100", response.sessionId());
        assertEquals("2", response.calleeId());
        assertEquals(ConsultationCallStatus.RINGING, response.status());
        assertEquals(30, java.time.Duration.between(response.createdAt(), response.ringingExpiresAt()).getSeconds());
        var order = inOrder(accounts);
        order.verify(accounts).findByIdForUpdate(1L);
        order.verify(accounts).findByIdForUpdate(2L);
        verify(media, never()).join(anyString(), anyString());
        assertThrows(AppException.class, () -> service.start(9L, 100L, UUID.randomUUID()));
    }

    @Test void duplicateStartReturnsSameCallAndBusyUsersCannotStartAnother() {
        UUID request = UUID.randomUUID();
        var first = service.start(1L, 100L, request);
        var previous = ConsultationCall.builder().id(first.id()).sessionId(100L).callerId(1L).calleeId(2L)
                .requestId(request).status(ConsultationCallStatus.RINGING).build();
        when(calls.findByCallerIdAndRequestId(eq(1L), any())).thenAnswer(i -> request.equals(i.getArgument(1)) ? Optional.of(previous) : Optional.empty());
        assertEquals(first.id(), service.start(1L, 100L, request).id());
        when(calls.findCurrent(anyLong(), any(), any())).thenAnswer(i -> Long.valueOf(2L).equals(i.getArgument(0)) ? List.of(previous) : List.of());
        assertEquals(ErrorCode.CALL_BUSY, assertThrows(AppException.class,
                () -> service.start(1L, 100L, UUID.randomUUID())).getErrorCode());
        verify(calls, times(1)).save(any());
    }

    @Test void completedSessionAndDisabledRecipientBlockCallCreation() {
        session.setStatus(ConsultationStatus.COMPLETED);
        assertThrows(AppException.class, () -> service.start(1L, 100L, UUID.randomUUID()));
        session.setStatus(ConsultationStatus.ACTIVE);
        when(accounts.findByIdForUpdate(2L)).thenReturn(Optional.of(UserAccount.builder().status(AccountStatus.INACTIVE).build()));
        assertThrows(AppException.class, () -> service.start(1L, 100L, UUID.randomUUID()));
        verify(calls, never()).save(any());
    }

    @Test void onlyCalleeCanAcceptOrRejectAndOnlyCallerCanCancelRinging() {
        var call = call(ConsultationCallStatus.RINGING);
        assertThrows(AppException.class, () -> service.accept(1L, call.getId()));
        assertThrows(AppException.class, () -> service.reject(1L, call.getId()));
        assertThrows(AppException.class, () -> service.end(2L, call.getId()));
        assertEquals(ConsultationCallStatus.CONNECTING, service.accept(2L, call.getId()).status());
        assertThrows(AppException.class, () -> service.reject(2L, call.getId()));
    }

    @Test void expiredRingCannotBeAcceptedAndNeverIssuesMediaCredentials() {
        var call = call(ConsultationCallStatus.RINGING);
        call.setRingingExpiresAt(Instant.now().minusSeconds(1));
        assertEquals(ConsultationCallStatus.MISSED, service.accept(2L, call.getId()).status());
        assertThrows(AppException.class, () -> service.token(2L, call.getId(), UUID.randomUUID()));
        verifyNoInteractions(media);
    }

    @Test void tokenRequiresAcceptedCallAndTabOwnership() {
        var call = call(ConsultationCallStatus.RINGING);
        UUID tab = UUID.randomUUID();
        assertThrows(AppException.class, () -> service.token(1L, call.getId(), tab));
        call.setStatus(ConsultationCallStatus.CONNECTING); call.setAcceptedAt(Instant.now());
        when(media.join(call.roomName(), "caller")).thenReturn(new LiveKitGateway.JoinCredentials("wss://test", "token"));
        assertEquals("token", service.token(1L, call.getId(), tab).token());
        assertEquals(tab, call.getCallerClientId());
        assertEquals(ErrorCode.CALL_DEVICE_BUSY, assertThrows(AppException.class,
                () -> service.token(1L, call.getId(), UUID.randomUUID())).getErrorCode());
        verify(media, times(1)).join(anyString(), anyString());
    }

    @Test void bothParticipantsMustConnectBeforeDurationStartsAndWrongTabCannotHeartbeat() {
        var call = call(ConsultationCallStatus.CONNECTING);
        UUID caller = UUID.randomUUID(), callee = UUID.randomUUID();
        call.setCallerClientId(caller); call.setCalleeClientId(callee);
        assertThrows(AppException.class, () -> service.heartbeat(1L, call.getId(), UUID.randomUUID()));
        assertEquals(ConsultationCallStatus.CONNECTING, service.heartbeat(1L, call.getId(), caller).status());
        assertNull(call.getStartedAt());
        assertEquals(ConsultationCallStatus.ACTIVE, service.heartbeat(2L, call.getId(), callee).status());
        assertNotNull(call.getStartedAt());
    }

    @Test void maintenanceEndsDisconnectedCallsClosesMediaAndProjectsOneChatMessage() {
        var call = call(ConsultationCallStatus.ACTIVE);
        call.setStartedAt(Instant.now().minusSeconds(120));
        call.setCallerSeenAt(Instant.now()); call.setCalleeSeenAt(Instant.now().minusSeconds(46));
        service.maintain(call.getId());
        assertEquals(ConsultationCallStatus.ENDED, call.getStatus());
        assertEquals("CONNECTION_LOST", call.getEndReason());
        assertTrue(call.isMessageProjected()); assertTrue(call.isRoomClosed());
        var captured = ArgumentCaptor.forClass(ConsultationMessage.class);
        verify(messages).save(captured.capture());
        assertEquals("call-" + call.getId(), captured.getValue().getId());
        assertEquals(call.getId().toString(), captured.getValue().getCallId());
        assertEquals(ConsultationParticipantRole.SYSTEM, captured.getValue().getSenderRole());
        assertTrue(captured.getValue().getCallDurationSeconds() >= 120);
        service.maintain(call.getId());
        verify(media, times(1)).close(call.roomName());
        verify(messages, times(1)).save(any(ConsultationMessage.class));
    }

    @Test void sessionEndStopsCallAndFailedCleanupIsRetriedWithoutDuplicatingHistory() {
        var call = call(ConsultationCallStatus.ACTIVE);
        session.setStatus(ConsultationStatus.COMPLETED);
        doThrow(new AppException(ErrorCode.CALL_SERVICE_UNAVAILABLE)).doNothing().when(media).close(call.roomName());
        service.maintain(call.getId());
        assertEquals("SESSION_ENDED", call.getEndReason()); assertFalse(call.isRoomClosed());
        service.maintain(call.getId());
        assertTrue(call.isRoomClosed());
        verify(messages, times(1)).save(any(ConsultationMessage.class));
    }

    @Test void cancelledCallEndsIdempotentlyAndOutsidersCannotAccessIt() {
        var call = call(ConsultationCallStatus.RINGING);
        assertThrows(AppException.class, () -> service.end(9L, call.getId()));
        assertEquals(ConsultationCallStatus.CANCELLED, service.end(1L, call.getId()).status());
        Instant endedAt = call.getEndedAt();
        service.end(1L, call.getId());
        assertEquals(endedAt, call.getEndedAt());
    }
}
