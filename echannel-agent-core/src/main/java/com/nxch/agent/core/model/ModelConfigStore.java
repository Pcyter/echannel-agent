package com.nxch.agent.core.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.UUID;

/**
 * 管理端模型接入配置的本地持久化：临时文件 + 原子替换，启动加载，损坏时安全回退空配置。
 *
 * <p>文件内容可能含管理员录入的凭证引用，因此任何日志均不输出文件正文。</p>
 */
@Slf4j
public class ModelConfigStore {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Path path;

    /** 例外：文件路径为标量配置，由装配层传入。 */
    public ModelConfigStore(String configFilePath) {
        this.path = Path.of(configFilePath == null || configFilePath.isBlank()
                ? "./data/model-config/model-config.json" : configFilePath.trim());
    }

    public Path path() {
        return path;
    }

    /** 文件指纹（不存在或不可读时为 null），供多进程实例感知外部写入。 */
    public FileStamp fingerprint() {
        try {
            return Files.exists(path) ? new FileStamp(Files.getLastModifiedTime(path), Files.size(path)) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** 读取持久化配置；文件缺失或损坏时返回空配置并记录可诊断日志，不生成虚构条目。 */
    public synchronized PersistedConfig load() {
        if (!Files.exists(path)) {
            return PersistedConfig.empty();
        }
        try {
            String raw = Files.readString(path);
            if (raw.isBlank()) {
                return PersistedConfig.empty();
            }
            PersistedConfig parsed = MAPPER.readValue(raw, PersistedConfig.class);
            if (parsed == null || parsed.entries() == null) {
                return PersistedConfig.empty();
            }
            return parsed;
        } catch (Exception e) {
            log.error("model.config.load.failed path={} reason={}", path, e.getClass().getSimpleName());
            return PersistedConfig.empty();
        }
    }

    /** 原子保存配置，返回保存后的配置；写失败时保留旧文件不动。 */
    public synchronized PersistedConfig save(PersistedConfig config) {
        if (config == null || config.entries() == null) {
            throw new IllegalArgumentException("模型配置不能为空");
        }
        try {
            Path parent = path.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path temp = path.resolveSibling(path.getFileName() + "." + UUID.randomUUID() + ".tmp");
            try {
                Files.writeString(temp, MAPPER.writeValueAsString(config));
                try {
                    Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
            return config;
        } catch (IOException e) {
            log.error("model.config.save.failed path={} reason={}", path, e.getClass().getSimpleName());
            throw new IllegalStateException("模型配置保存失败：" + e.getClass().getSimpleName(), e);
        }
    }

    public record FileStamp(FileTime modified, long size) {
    }

    public record PersistedConfig(List<ModelEntry> entries, String vision, String reasoning,
                                  String lightweight, String fallback) {
        public PersistedConfig {
            entries = entries == null ? List.of() : List.copyOf(entries);
            vision = vision == null ? "" : vision;
            reasoning = reasoning == null ? "" : reasoning;
            lightweight = lightweight == null ? "" : lightweight;
            fallback = fallback == null ? "" : fallback;
        }

        public static PersistedConfig empty() {
            return new PersistedConfig(List.of(), "", "", "", "");
        }
    }
}
