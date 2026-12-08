package fit.iuh.se.hsapplication.controller.member;

import fit.iuh.se.hsapplication.dto.auth.UserAuthentication;
import fit.iuh.se.hsnotification.reminder.*;
import fit.iuh.se.hsshared.dto.response.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController @RequestMapping("/api/member/reminders") @RequiredArgsConstructor
public class MeasurementReminderController {
    private final MeasurementReminderService service;
    private final MobileReminderActionService mobileActions;

    @GetMapping
    public ApiResponse<List<MeasurementReminderService.ScheduleView>> list(@AuthenticationPrincipal UserAuthentication user) {
        return new ApiResponse<>(service.list(user.getUserId()));
    }
    @PostMapping
    public ApiResponse<MeasurementReminderService.ScheduleView> create(@AuthenticationPrincipal UserAuthentication user,
            @RequestBody MeasurementReminderService.ScheduleInput input) {
        return new ApiResponse<>(service.save(user.getUserId(), null, input));
    }
    @PutMapping("/{id}")
    public ApiResponse<MeasurementReminderService.ScheduleView> update(@AuthenticationPrincipal UserAuthentication user,
            @PathVariable UUID id, @RequestBody MeasurementReminderService.ScheduleInput input) {
        return new ApiResponse<>(service.save(user.getUserId(), id, input));
    }
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@AuthenticationPrincipal UserAuthentication user, @PathVariable UUID id) {
        service.delete(user.getUserId(), id); return new ApiResponse<>((Void) null);
    }
    @GetMapping("/mobile-state")
    public ApiResponse<MeasurementReminderService.MobileState> mobileState(@AuthenticationPrincipal UserAuthentication user) {
        return new ApiResponse<>(service.mobileState(user.getUserId()));
    }
    @PostMapping("/mobile-actions")
    public ApiResponse<ReminderOccurrence> mobileAction(@AuthenticationPrincipal UserAuthentication user,
            @RequestBody @Valid MobileReminderActionService.Action action) {
        return new ApiResponse<>(mobileActions.apply(user.getUserId(), action));
    }

}
