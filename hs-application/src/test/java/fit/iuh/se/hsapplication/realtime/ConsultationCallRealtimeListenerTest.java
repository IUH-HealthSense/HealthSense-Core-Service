package fit.iuh.se.hsapplication.realtime;

import fit.iuh.se.hschat.dto.response.*;
import fit.iuh.se.hschat.entity.ConsultationCall;
import fit.iuh.se.hschat.entity.enums.ConsultationCallStatus;
import fit.iuh.se.hschat.service.call.*;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ConsultationCallRealtimeListenerTest {
    @Test void stateGoesOnlyToBothParticipantsAndHistoryToSessionTopic() {
        var publisher = mock(WebSocketRealtimePublisher.class);
        var listener = new ConsultationCallRealtimeListener(publisher, "/queue", "/topic");
        var response = ConsultationCallResponse.from(ConsultationCall.builder().id(UUID.randomUUID())
                .sessionId(100L).callerId(1L).calleeId(2L).status(ConsultationCallStatus.RINGING).build());
        listener.changed(new CallChanged(response));
        verify(publisher).publish(eq("/queue/consultation-calls/1"), any());
        verify(publisher).publish(eq("/queue/consultation-calls/2"), any());
        listener.message(new CallMessageProjected(ConsultationMessageResponse.builder().sessionId(100L).build()));
        verify(publisher).publish(eq("/topic/consultation-sessions/100"), any());
        verifyNoMoreInteractions(publisher);
    }
}
