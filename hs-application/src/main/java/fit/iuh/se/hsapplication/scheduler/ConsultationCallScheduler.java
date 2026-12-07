package fit.iuh.se.hsapplication.scheduler;

import fit.iuh.se.hschat.repository.ConsultationCallRepository;
import fit.iuh.se.hschat.service.call.ConsultationCallService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component @RequiredArgsConstructor @Slf4j
public class ConsultationCallScheduler {
    private final ConsultationCallRepository calls;
    private final ConsultationCallService service;

    @Scheduled(fixedDelayString = "${app.consultation.calls.scheduler-delay-ms:3000}")
    @SchedulerLock(name = "consultationVoiceCalls", lockAtMostFor = "PT2M")
    public void tick() {
        // Snapshot the IDs before mutating statuses; one transaction/lock per call.
        for (var id : calls.findMaintenanceIds(ConsultationCallService.LIVE, PageRequest.of(0, 200))) {
            try { service.maintain(id); }
            catch (RuntimeException e) { log.warn("Voice call maintenance will retry for {}", id, e); }
        }
    }
}
