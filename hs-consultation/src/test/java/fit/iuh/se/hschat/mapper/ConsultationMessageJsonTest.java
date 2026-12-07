package fit.iuh.se.hschat.mapper;

import fit.iuh.se.hschat.dto.response.ConsultationMessageResponse;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class ConsultationMessageJsonTest {
    @Test
    void messageIdsAreStringsForBothHttpAndRealtimeConsumers() {
        var message = ConsultationMessageResponse.builder()
                .id("6b16aae22f570046d3a678da")
                .sessionId(2129918469997727744L).senderId(2086670349981847552L)
                .attachmentSize(1530598L).build();
        var mapper = JsonMapper.builder().build();
        var json = mapper.readTree(mapper.writeValueAsString(message));
        assertTrue(json.get("sessionId").isString());
        assertEquals("2129918469997727744", json.get("sessionId").asString());
        assertTrue(json.get("senderId").isString());
        assertEquals("2086670349981847552", json.get("senderId").asString());
        assertTrue(json.get("attachmentSize").isNumber());
        assertEquals(1530598L, json.get("attachmentSize").asLong());
    }
}
