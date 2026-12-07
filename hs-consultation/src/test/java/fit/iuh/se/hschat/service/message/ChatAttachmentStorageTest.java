package fit.iuh.se.hschat.service.message;

import fit.iuh.se.hschat.entity.PendingChatAttachment;
import fit.iuh.se.hschat.repository.ConsultationMessageRepository;
import fit.iuh.se.hschat.repository.PendingChatAttachmentRepository;
import fit.iuh.se.hschat.security.ChatAttachmentCipher;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import java.time.Instant;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class ChatAttachmentStorageTest {
    private final S3Client s3 = mock(S3Client.class);
    private final PendingChatAttachmentRepository pending = mock(PendingChatAttachmentRepository.class);
    private final ConsultationMessageRepository messages = mock(ConsultationMessageRepository.class);
    private final ChatAttachmentCipher cipher = new ChatAttachmentCipher(Base64.getEncoder().encodeToString(new byte[32]));
    private final ChatAttachmentStorage storage = new ChatAttachmentStorage(s3, cipher, pending, messages, "private-chat", "ap-southeast-1");

    @Test
    void missingBucketIsCreatedPrivatelyAndEncryptedUploadRetried() {
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(NoSuchBucketException.builder().statusCode(404).build())
                .thenReturn(PutObjectResponse.builder().build());
        when(s3.headBucket(any(HeadBucketRequest.class))).thenThrow(S3Exception.builder().statusCode(404).build());
        String key = storage.upload(10L, "message", "result.pdf", new byte[]{1, 2, 3});
        var request = ArgumentCaptor.forClass(CreateBucketRequest.class);
        verify(s3).createBucket(request.capture());
        assertEquals("private-chat", request.getValue().bucket());
        assertNull(request.getValue().acl());
        assertEquals("ap-southeast-1", request.getValue().createBucketConfiguration().locationConstraintAsString());
        verify(s3, times(2)).putObject(argThat((PutObjectRequest item) -> item.key().equals(key)), any(RequestBody.class));
        verify(s3, never()).putBucketPolicy(any(PutBucketPolicyRequest.class));
    }

    @Test
    void accessDeniedDoesNotCreateBucketAndReturnsActionableServiceError() {
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(S3Exception.builder().statusCode(403).build());
        var error = assertThrows(fit.iuh.se.hsshared.advice.entity.AppException.class,
                () -> storage.upload(10L, "message", "result.pdf", new byte[]{1}));
        assertEquals(fit.iuh.se.hsshared.advice.entity.enums.ErrorCode.FILE_STORAGE_UNAVAILABLE, error.getErrorCode());
        verify(s3, never()).createBucket(any(CreateBucketRequest.class));
        verify(s3, never()).headBucket(any(HeadBucketRequest.class));
    }

    @Test
    void bucketCreatedConcurrentlyIsAcceptedAndUploadRetriesOnlyOnce() {
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(NoSuchBucketException.builder().statusCode(404).build())
                .thenReturn(PutObjectResponse.builder().build());
        when(s3.headBucket(any(HeadBucketRequest.class))).thenReturn(HeadBucketResponse.builder().build());
        storage.upload(10L, "message", "result.pdf", new byte[]{1});
        verify(s3, never()).createBucket(any(CreateBucketRequest.class));
        verify(s3, times(2)).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void createBucketDeniedReturnsStorageErrorWithoutMakingAnythingPublic() {
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(NoSuchBucketException.builder().statusCode(404).build());
        when(s3.headBucket(any(HeadBucketRequest.class))).thenThrow(S3Exception.builder().statusCode(404).build());
        when(s3.createBucket(any(CreateBucketRequest.class))).thenThrow(S3Exception.builder().statusCode(403).build());
        var error = assertThrows(fit.iuh.se.hsshared.advice.entity.AppException.class,
                () -> storage.upload(10L, "message", "result.pdf", new byte[]{1}));
        assertEquals(fit.iuh.se.hsshared.advice.entity.enums.ErrorCode.FILE_STORAGE_UNAVAILABLE, error.getErrorCode());
        verify(s3, times(1)).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        verify(s3, never()).putBucketPolicy(any(PutBucketPolicyRequest.class));
    }

    @Test
    void onlyCiphertextReachesMinioAndCleanupRecordPrecedesUpload() throws Exception {
        byte[] original = "%PDF-1.7 medical result".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String key = storage.upload(10L, "message", "C:\\private\\Kết quả khám.pdf", original);
        ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
        ArgumentCaptor<RequestBody> body = ArgumentCaptor.forClass(RequestBody.class);
        var order = inOrder(pending, s3);
        order.verify(pending).save(any(PendingChatAttachment.class));
        order.verify(s3).putObject(request.capture(), body.capture());
        assertEquals("private-chat", request.getValue().bucket());
        assertEquals("application/octet-stream", request.getValue().contentType());
        assertTrue(key.startsWith("sessions/10/"));
        assertTrue(key.matches("sessions/10/Kết_quả_khám_\\d{8}_\\d{6}_\\d{3}\\.pdf\\.enc"));
        assertEquals(List.of("*"), request.getValue().overrideConfiguration().orElseThrow().headers().get("If-None-Match"));
        try (var stream = body.getValue().contentStreamProvider().newStream()) {
            byte[] encrypted = stream.readAllBytes();
            assertArrayEquals(original, cipher.decrypt(encrypted, key));
            assertFalse(new String(encrypted, java.nio.charset.StandardCharsets.UTF_8).contains("medical result"));
        }
    }

    @Test
    void cleanupKeepsAttachedObjectsDeletesOrphansAndRetriesDeleteFailures() {
        var attached = new PendingChatAttachment("a", "attached.enc", Instant.EPOCH);
        var abandoned = new PendingChatAttachment("b", "abandoned.enc", Instant.EPOCH);
        var failed = new PendingChatAttachment("c", "retry.enc", Instant.EPOCH);
        when(pending.findTop100ByCreatedAtBeforeOrderByCreatedAtAsc(any())).thenReturn(List.of(attached, abandoned, failed));
        when(messages.existsByAttachmentUrl("attached.enc")).thenReturn(true);
        when(s3.deleteObject(argThat((DeleteObjectRequest request) -> request.key().equals("retry.enc"))))
                .thenThrow(new IllegalStateException("offline"));
        storage.cleanupAbandonedUploads();
        verify(s3, never()).deleteObject(argThat((DeleteObjectRequest request) -> request.key().equals("attached.enc")));
        verify(s3).deleteObject(argThat((DeleteObjectRequest request) -> request.key().equals("abandoned.enc")));
        verify(pending).deleteById("a");
        verify(pending).deleteById("b");
        verify(pending, never()).deleteById("c");
    }
}
