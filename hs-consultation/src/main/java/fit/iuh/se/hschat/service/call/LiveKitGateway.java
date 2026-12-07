package fit.iuh.se.hschat.service.call;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.*;
import fit.iuh.se.hsshared.advice.entity.AppException;
import fit.iuh.se.hsshared.advice.entity.enums.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/** LiveKit's documented JWT grants and Twirp RoomService; no credentials leave the backend. */
@Component
public class LiveKitGateway {
    private final String url;
    private final String apiKey;
    private final String secret;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public LiveKitGateway(@Value("${app.livekit.url:}") String url, @Value("${app.livekit.api-key:}") String apiKey,
            @Value("${app.livekit.api-secret:}") String secret, ObjectMapper mapper) {
        this.url = url; this.apiKey = apiKey; this.secret = secret; this.mapper = mapper;
    }

    public void requireConfigured() {
        if (url.isBlank() || apiKey.isBlank() || secret.getBytes(StandardCharsets.UTF_8).length < 32)
            throw new AppException(ErrorCode.CALL_SERVICE_UNAVAILABLE);
    }

    public record JoinCredentials(String url, String token) {}

    public JoinCredentials join(String room, String identity) {
        requireConfigured();
        invoke("CreateRoom", Map.of("name", room, "max_participants", 2, "empty_timeout", 60, "departure_timeout", 20),
                Map.of("roomCreate", true), false);
        return new JoinCredentials(url, sign(identity, Map.of("room", room, "roomJoin", true, "canSubscribe", true,
                "canPublish", true, "canPublishData", false, "canPublishSources", List.of("microphone"))));
    }

    public void close(String room) {
        requireConfigured();
        // Cloud explicitly revokes even cached tokens. Self-hosted deployments additionally rely on the short TTL.
        for (String identity : List.of("caller", "callee"))
            invoke("RemoveParticipant", Map.of("room", room, "identity", identity,
                    "revoke_token_ts", Instant.now().plusSeconds(10).getEpochSecond()),
                    Map.of("room", room, "roomAdmin", true), true);
        invoke("DeleteRoom", Map.of("room", room), Map.of("roomCreate", true), true);
    }

    String sign(String identity, Map<String, Object> grants) {
        requireConfigured();
        Instant now = Instant.now();
        try {
            var claims = new JWTClaimsSet.Builder().issuer(apiKey).subject(identity)
                    .issueTime(Date.from(now)).notBeforeTime(Date.from(now.minusSeconds(1)))
                    .expirationTime(Date.from(now.plusSeconds(60))).claim("video", grants).build();
            var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
            jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new AppException(ErrorCode.CALL_SERVICE_UNAVAILABLE);
        }
    }

    private void invoke(String method, Map<String, Object> body, Map<String, Object> grants, boolean ignoreMissing) {
        try {
            String base = url.replaceFirst("^wss://", "https://").replaceFirst("^ws://", "http://").replaceAll("/+$", "");
            var request = HttpRequest.newBuilder(URI.create(base + "/twirp/livekit.RoomService/" + method))
                    .timeout(Duration.ofSeconds(5)).header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + sign("healthsense-server", grants))
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build();
            var response = http.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() / 100 != 2 && !(ignoreMissing && response.statusCode() == 404))
                throw new AppException(ErrorCode.CALL_SERVICE_UNAVAILABLE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AppException(ErrorCode.CALL_SERVICE_UNAVAILABLE);
        } catch (java.io.IOException | IllegalArgumentException e) {
            throw new AppException(ErrorCode.CALL_SERVICE_UNAVAILABLE);
        }
    }
}
