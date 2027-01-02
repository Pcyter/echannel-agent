package com.nxch.agent.app.attachment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.core.attachment.AttachmentRef;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * 本地磁盘附件存储：文件落盘到 {@code agent.attachment.dir}，按 {@code userId/attachmentId} 组织。
 *
 * <p>元数据以同名 {@code .json} 旁路文件保存（文件名、MIME、上传时间），重启后仍可校验归属与过期；
 * 保留期由 {@code agent.attachment.ttl-minutes} 控制（默认 7 天）。启动时清理一次过期文件。</p>
 */
@Component
@Slf4j
public class LocalAttachmentService implements AttachmentService {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ID_PATTERN = "[A-Za-z0-9-]{8,64}";

    private final Path baseDir;
    private final long ttlMillis;

    @Autowired
    public LocalAttachmentService(
            @Value("${agent.attachment.dir:./data/attachments}") String dir,
            @Value("${agent.attachment.ttl-minutes:10080}") long ttlMinutes) {
        this(Path.of(dir).toAbsolutePath().normalize(), Math.max(1L, ttlMinutes) * 60_000L);
    }

    /** 测试/内部装配：直接指定目录与毫秒级保留期。 */
    public LocalAttachmentService(Path baseDir, long ttlMillis) {
        this.baseDir = baseDir.toAbsolutePath().normalize();
        this.ttlMillis = Math.max(0L, ttlMillis);
    }

    @PostConstruct
    void purgeOnStartup() {
        purgeExpired();
    }

    @Override
    public AttachmentRef store(String userId, String fileName, String contentType, byte[] content) {
        String id = UUID.randomUUID().toString();
        Path userDir = userDir(userId);
        try {
            Files.createDirectories(userDir);
            Files.write(userDir.resolve(id + ".bin"), content);
            Meta meta = new Meta(id, safeFileName(fileName), contentType, System.currentTimeMillis(), content.length);
            Files.writeString(userDir.resolve(id + ".json"), MAPPER.writeValueAsString(meta), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AttachmentStorageException("附件保存失败", e);
        }
        return new AttachmentRef(id, safeFileName(fileName), contentType);
    }

    @Override
    public Optional<AttachmentContent> load(String userId, String attachmentId) {
        Meta meta = readMeta(userDir(userId), attachmentId);
        if (meta == null) {
            return Optional.empty();
        }
        Path userDir = userDir(userId);
        Path file = userDir.resolve(meta.attachmentId() + ".bin");
        try {
            if (!Files.exists(file)) {
                return Optional.empty();
            }
            return Optional.of(new AttachmentContent(meta.attachmentId(), meta.fileName(), meta.contentType(),
                    Files.readAllBytes(file), meta.uploadedAt()));
        } catch (IOException e) {
            log.warn("附件读取失败 attachmentId={}", attachmentId, e);
            return Optional.empty();
        }
    }

    @Override
    public boolean exists(String userId, String attachmentId) {
        return readMeta(userDir(userId), attachmentId) != null;
    }

    @Override
    public void purgeExpired() {
        if (!Files.exists(baseDir)) {
            return;
        }
        try (Stream<Path> users = Files.list(baseDir)) {
            users.filter(Files::isDirectory).forEach(this::purgeUserDir);
        } catch (IOException e) {
            log.warn("附件过期清理失败", e);
        }
    }

    private void purgeUserDir(Path userDir) {
        try (Stream<Path> files = Files.list(userDir)) {
            files.filter(path -> path.getFileName().toString().endsWith(".json")).forEach(metaPath -> {
                try {
                    Meta meta = decodeMeta(Files.readString(metaPath, StandardCharsets.UTF_8));
                    if (meta == null || expired(meta)) {
                        deleteQuietly(metaPath);
                        if (meta != null) {
                            deleteQuietly(userDir.resolve(meta.attachmentId() + ".bin"));
                        }
                    }
                } catch (IOException e) {
                    log.warn("附件元数据读取失败 path={}", metaPath.getFileName(), e);
                }
            });
        } catch (IOException e) {
            log.warn("附件用户目录清理失败", e);
        }
    }

    /** 读取仍有效的元数据；不存在、ID 非法或已过期时返回 null（过期立即删除）。 */
    private Meta readMeta(Path userDir, String attachmentId) {
        if (attachmentId == null || !attachmentId.matches(ID_PATTERN)) {
            return null;
        }
        Path metaPath = userDir.resolve(attachmentId + ".json");
        if (!Files.exists(metaPath)) {
            return null;
        }
        try {
            Meta meta = decodeMeta(Files.readString(metaPath, StandardCharsets.UTF_8));
            if (meta == null) {
                return null;
            }
            if (expired(meta)) {
                deleteQuietly(metaPath);
                deleteQuietly(userDir.resolve(attachmentId + ".bin"));
                return null;
            }
            return meta;
        } catch (IOException e) {
            log.warn("附件元数据读取失败 attachmentId={}", attachmentId, e);
            return null;
        }
    }

    private Meta decodeMeta(String raw) {
        try {
            return MAPPER.readValue(raw, Meta.class);
        } catch (Exception e) {
            return null;
        }
    }

    private boolean expired(Meta meta) {
        return meta.uploadedAt() + ttlMillis < System.currentTimeMillis();
    }

    private Path userDir(String userId) {
        String dirName = encodedUser(userId);
        Path dir = baseDir.resolve(dirName).normalize();
        if (!dir.startsWith(baseDir)) {
            throw new IllegalArgumentException("用户标识非法");
        }
        return dir;
    }

    private static String encodedUser(String userId) {
        String raw = userId == null || userId.isBlank() ? "anonymous" : userId.trim();
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
        if (encoded.length() <= 120) {
            return encoded;
        }
        return sha256(raw);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static String safeFileName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "attachment";
        }
        String name = Path.of(fileName).getFileName().toString();
        return name.length() > 200 ? name.substring(0, 200) : name;
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 清理失败不影响主流程
        }
    }

    /** 旁路元数据 JSON。 */
    record Meta(String attachmentId, String fileName, String contentType, long uploadedAt, long size) {
    }
}
