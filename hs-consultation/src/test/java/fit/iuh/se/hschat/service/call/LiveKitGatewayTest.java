package fit.iuh.se.hschat.service.call;

import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jose.crypto.MACVerifier;
import com.sun.net.httpserver.HttpServer;
import fit.iuh.se.hsshared.advice.entity.AppException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LiveKitGatewayTest {
    private final String secret = "test-only-secret-with-at-least-32-bytes";

    @Test void joinTokenIsRoomScopedShortLivedAndMicrophoneOnly() throws Exception {
        var gateway = new LiveKitGateway("wss://test.livekit.cloud", "test-key", secret, JsonMapper.builder().build());
        String signed = gateway.sign("caller", Map.of("room", "opaque-room", "roomJoin", true,
                "canPublishSources", List.of("microphone"), "canPublishData", false));
        var jwt = SignedJWT.parse(signed);
        assertTrue(jwt.verify(new MACVerifier(secret.getBytes(StandardCharsets.UTF_8))));
        var claims = jwt.getJWTClaimsSet();
        assertEquals("caller", claims.getSubject()); assertEquals("test-key", claims.getIssuer());
        assertTrue(claims.getExpirationTime().toInstant().isBefore(Instant.now().plusSeconds(61)));
        assertEquals("opaque-room", claims.getJSONObjectClaim("video").get("room"));
        assertFalse(signed.contains(secret));
    }

    @Test void roomApiUsesTwoParticipantsAndCloseRevokesBothThenDeletesRoom() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var mapper = JsonMapper.builder().build();
        List<String> methods = new ArrayList<>();
        List<String> bodies = new ArrayList<>();
        server.createContext("/twirp/livekit.RoomService/", exchange -> {
            methods.add(exchange.getRequestURI().getPath());
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            assertTrue(exchange.getRequestHeaders().getFirst("Authorization").startsWith("Bearer "));
            byte[] bytes = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start();
        try {
            var gateway = new LiveKitGateway("ws://127.0.0.1:" + server.getAddress().getPort(), "test-key", secret, mapper);
            var credentials = gateway.join("opaque-room", "callee");
            var jwt = SignedJWT.parse(credentials.token());
            assertEquals(List.of("microphone"), jwt.getJWTClaimsSet().getJSONObjectClaim("video").get("canPublishSources"));
            assertEquals(false, jwt.getJWTClaimsSet().getJSONObjectClaim("video").get("canPublishData"));
            assertEquals(2, mapper.readTree(bodies.getFirst()).get("max_participants").asInt());
            gateway.close("opaque-room");
            assertEquals(4, methods.size()); assertTrue(methods.getLast().endsWith("DeleteRoom"));
            assertEquals("caller", mapper.readTree(bodies.get(1)).get("identity").asString());
            assertEquals("callee", mapper.readTree(bodies.get(2)).get("identity").asString());
            assertTrue(mapper.readTree(bodies.get(1)).get("revoke_token_ts").asLong() > Instant.now().getEpochSecond());
        } finally { server.stop(0); }
    }

    @Test void missingConfigurationFailsClosed() {
        assertThrows(AppException.class, () -> new LiveKitGateway("", "", "", JsonMapper.builder().build()).requireConfigured());
    }
}
