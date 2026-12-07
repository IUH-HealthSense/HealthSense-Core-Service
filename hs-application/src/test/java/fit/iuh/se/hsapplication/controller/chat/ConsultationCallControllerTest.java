package fit.iuh.se.hsapplication.controller.chat;

import fit.iuh.se.hsapplication.dto.auth.UserAuthentication;
import fit.iuh.se.hschat.service.call.*;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class ConsultationCallControllerTest {
    private final ConsultationCallService calls = mock(ConsultationCallService.class);
    private final ConsultationCallController controller = new ConsultationCallController(calls);
    private final UserAuthentication user = UserAuthentication.builder().userId(42L).build();

    @Test void everyActionDerivesActorFromAuthentication() {
        UUID id = UUID.randomUUID(), client = UUID.randomUUID(), request = UUID.randomUUID();
        controller.start(user, 100L, new ConsultationCallController.StartCall(request));
        controller.current(user); controller.accept(user, id); controller.reject(user, id); controller.end(user, id);
        controller.heartbeat(user, id, new ConsultationCallController.CallClient(client));
        verify(calls).start(42L, 100L, request); verify(calls).current(42L);
        verify(calls).accept(42L, id); verify(calls).reject(42L, id); verify(calls).end(42L, id);
        verify(calls).heartbeat(42L, id, client);
        verifyNoMoreInteractions(calls);
    }

    @Test void credentialsAreNeverCacheable() {
        UUID id = UUID.randomUUID(), client = UUID.randomUUID();
        var credentials = new LiveKitGateway.JoinCredentials("wss://test.livekit.cloud", "test-token");
        when(calls.token(42L, id, client)).thenReturn(credentials);
        var response = controller.token(user, id, new ConsultationCallController.CallClient(client));
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertSame(credentials, response.getBody().getData());
    }
}
