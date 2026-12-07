package fit.iuh.se.hsapplication.realtime;

import fit.iuh.se.hschat.service.call.*;
import fit.iuh.se.hsshared.dto.response.ApiResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.*;

@Component
public class ConsultationCallRealtimeListener {
    private final WebSocketRealtimePublisher publisher;
    private final String queuePrefix;
    private final String topicPrefix;
    public ConsultationCallRealtimeListener(WebSocketRealtimePublisher publisher,
            @Value("${app.websocket.queue-prefix}") String queuePrefix,
            @Value("${app.websocket.topic-prefix}") String topicPrefix) {
        this.publisher = publisher; this.queuePrefix = queuePrefix; this.topicPrefix = topicPrefix;
    }
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void changed(CallChanged event) {
        for (String id : java.util.List.of(event.call().callerId(), event.call().calleeId()))
            publisher.publish(queuePrefix + "/consultation-calls/" + id, new ApiResponse<>(event.call()));
    }
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void message(CallMessageProjected event) {
        publisher.publish(topicPrefix + "/consultation-sessions/" + event.message().getSessionId(), new ApiResponse<>(event.message()));
    }
}
