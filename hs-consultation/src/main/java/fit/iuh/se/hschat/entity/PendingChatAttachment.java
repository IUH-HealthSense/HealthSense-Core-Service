package fit.iuh.se.hschat.entity;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import java.time.Instant;

/** Durable cleanup record written before uploading; never TTL-delete before deleting the object. */
@Document("pending_chat_attachments")
public record PendingChatAttachment(@Id String id, String objectKey, Instant createdAt) {}
