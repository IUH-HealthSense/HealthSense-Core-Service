package fit.iuh.se.hschat.repository;

import fit.iuh.se.hschat.entity.ConsultationCall;
import fit.iuh.se.hschat.entity.enums.ConsultationCallStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import java.util.*;

public interface ConsultationCallRepository extends JpaRepository<ConsultationCall, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from ConsultationCall c where c.id = :id")
    Optional<ConsultationCall> findByIdForUpdate(UUID id);

    Optional<ConsultationCall> findByCallerIdAndRequestId(Long callerId, UUID requestId);

    @Query("select c from ConsultationCall c where (c.callerId = :userId or c.calleeId = :userId) and c.status in :statuses order by c.createdAt desc")
    List<ConsultationCall> findCurrent(Long userId, Collection<ConsultationCallStatus> statuses, Pageable pageable);

    @Query("select c.id from ConsultationCall c where c.status in :statuses or c.roomClosed = false or c.messageProjected = false order by c.createdAt asc")
    List<UUID> findMaintenanceIds(Collection<ConsultationCallStatus> statuses, Pageable pageable);
}
