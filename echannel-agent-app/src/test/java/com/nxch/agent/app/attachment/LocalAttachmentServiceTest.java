package com.nxch.agent.app.attachment;

import com.nxch.agent.core.attachment.AttachmentRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class LocalAttachmentServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void storeLoadAndOwnershipIsolation() {
        LocalAttachmentService service = new LocalAttachmentService(tempDir, 60_000L);
        byte[] bytes = "hello image".getBytes(StandardCharsets.UTF_8);

        AttachmentRef ref = service.store("user-a", "shot.png", "image/png", bytes);

        assertThat(ref.attachmentId()).isNotBlank();
        assertThat(service.exists("user-a", ref.attachmentId())).isTrue();
        assertThat(service.exists("user-b", ref.attachmentId())).isFalse();

        Optional<AttachmentContent> loaded = service.load("user-a", ref.attachmentId());
        assertThat(loaded).isPresent();
        assertThat(loaded.get().data()).isEqualTo(bytes);
        assertThat(loaded.get().fileName()).isEqualTo("shot.png");
        assertThat(loaded.get().contentType()).isEqualTo("image/png");

        assertThat(service.load("user-b", ref.attachmentId())).isEmpty();
    }

    @Test
    void invalidAttachmentIdIsRejected() {
        LocalAttachmentService service = new LocalAttachmentService(tempDir, 60_000L);

        assertThat(service.load("user-a", "../../etc/passwd")).isEmpty();
        assertThat(service.load("user-a", "short")).isEmpty();
    }

    @Test
    void purgeRemovesExpiredFilesOnly() throws InterruptedException {
        LocalAttachmentService service = new LocalAttachmentService(tempDir, 5L);
        AttachmentRef ref = service.store("user-a", "old.png", "image/png", new byte[]{1, 2, 3});
        Thread.sleep(20L);

        service.purgeExpired();

        assertThat(service.load("user-a", ref.attachmentId())).isEmpty();
        assertThat(service.exists("user-a", ref.attachmentId())).isFalse();
    }
}
