package fit.iuh.se.hschat.repository;

import fit.iuh.se.hschat.entity.PendingChatAttachment;
import org.springframework.data.mongodb.repository.MongoRepository;
import java.time.Instant;
import java.util.List;

public interface PendingChatAttachmentRepository extends MongoRepository<PendingChatAttachment, String> {
    List<PendingChatAttachment> findTop100ByCreatedAtBeforeOrderByCreatedAtAsc(Instant cutoff);
}
