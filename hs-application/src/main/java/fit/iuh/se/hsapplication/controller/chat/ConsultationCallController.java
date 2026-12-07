package fit.iuh.se.hsapplication.controller.chat;

import fit.iuh.se.hsapplication.dto.auth.UserAuthentication;
import fit.iuh.se.hschat.dto.response.ConsultationCallResponse;
import fit.iuh.se.hschat.service.call.*;
import fit.iuh.se.hsshared.dto.response.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController @RequestMapping("/api") @RequiredArgsConstructor
public class ConsultationCallController {
    private final ConsultationCallService calls;
    public record StartCall(@NotNull UUID requestId) {}
    public record CallClient(@NotNull UUID clientId) {}

    @PostMapping("/consultation-sessions/{sessionId}/calls")
    public ApiResponse<ConsultationCallResponse> start(@AuthenticationPrincipal UserAuthentication user,
            @PathVariable Long sessionId, @RequestBody @Valid StartCall request) {
        return new ApiResponse<>(calls.start(user.getUserId(), sessionId, request.requestId()));
    }

    @GetMapping("/consultation-calls/current")
    public ApiResponse<ConsultationCallResponse> current(@AuthenticationPrincipal UserAuthentication user) {
        return new ApiResponse<>(calls.current(user.getUserId()));
    }

    @PostMapping("/consultation-calls/{id}/accept")
    public ApiResponse<ConsultationCallResponse> accept(@AuthenticationPrincipal UserAuthentication user, @PathVariable UUID id) {
        return new ApiResponse<>(calls.accept(user.getUserId(), id));
    }

    @PostMapping("/consultation-calls/{id}/reject")
    public ApiResponse<ConsultationCallResponse> reject(@AuthenticationPrincipal UserAuthentication user, @PathVariable UUID id) {
        return new ApiResponse<>(calls.reject(user.getUserId(), id));
    }

    @PostMapping("/consultation-calls/{id}/end")
    public ApiResponse<ConsultationCallResponse> end(@AuthenticationPrincipal UserAuthentication user, @PathVariable UUID id) {
        return new ApiResponse<>(calls.end(user.getUserId(), id));
    }

    @PostMapping("/consultation-calls/{id}/token")
    public ResponseEntity<ApiResponse<LiveKitGateway.JoinCredentials>> token(@AuthenticationPrincipal UserAuthentication user,
            @PathVariable UUID id, @RequestBody @Valid CallClient request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new ApiResponse<>(calls.token(user.getUserId(), id, request.clientId())));
    }

    @PostMapping("/consultation-calls/{id}/heartbeat")
    public ApiResponse<ConsultationCallResponse> heartbeat(@AuthenticationPrincipal UserAuthentication user,
            @PathVariable UUID id, @RequestBody @Valid CallClient request) {
        return new ApiResponse<>(calls.heartbeat(user.getUserId(), id, request.clientId()));
    }
}
