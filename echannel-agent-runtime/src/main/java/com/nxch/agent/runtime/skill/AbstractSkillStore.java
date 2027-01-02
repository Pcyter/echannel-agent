package com.nxch.agent.runtime.skill;

import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.config.AgentProperties.UserSkills;
import io.agentscope.core.skill.util.MarkdownSkillParser;
import io.agentscope.core.skill.util.MarkdownSkillParser.ParsedMarkdown;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * 任务 1.4/1.4b 公共骨架：个人与全局技能目录的原子写、启停状态与 trash 管理。
 *
 * <p>目录布局（owner 段 = 归一 userId 或 {@link SkillLocks#GLOBAL_OWNER}）：
 * <pre>
 *   &lt;root&gt;/&lt;owner&gt;/
 *     .trash/&lt;name&gt;-&lt;timestamp&gt;/   删除后的暂存目录
 *     .tmp-&lt;uuid&gt;/                原子写暂存目录（启动时清理）
 *     &lt;skill-name&gt;/
 *       SKILL.md                  正文（frontmatter + 指令）
 *       scripts/ references/ assets/  资源子目录（可选）
 *       skill.state.json          启停元状态（{"enabled":false}）
 * </pre>
 * 启用状态刻意放独立 {@code skill.state.json} 而非改写 SKILL.md 正文——正文是用户上传/对话
 * 生成物，改写会产生 diff 噪音并破坏"原文存档"语义；状态文件仅一行 JSON。
 */
public abstract class AbstractSkillStore {

    /** 启停状态文件名：独立于正文，避免改写用户原文。 */
    public static final String STATE_FILE = "skill.state.json";

    private final AgentProperties properties;
    private final SkillLocks locks;

    protected AbstractSkillStore(AgentProperties properties, SkillLocks locks) {
        this.properties = properties;
        this.locks = locks;
    }

    protected UserSkills userSkills() {
        return properties.userSkills();
    }

    /** 该 owner 的根目录：{@code <root>/<owner>}；全局层直接返回 globalRoot。 */
    protected abstract Path ownerDir(String userId);

    /** 该层锁的 owner 段：归一 userId 或 {@link SkillLocks#GLOBAL_OWNER}。 */
    protected abstract String lockOwner(String userId);

    /** 技能目录：{@code <ownerDir>/<name>}；name 先经白名单归一。 */
    Path skillDir(String userId, String name) {
        return ownerDir(userId).resolve(SkillPathNormalizer.safeSkillName(name));
    }

    /**
     * 列表（任务 1.4 {@code list}）：枚举该 owner 根下所有含 {@code SKILL.md} 的技能目录，
     * 返回只读 {@link SkillEntry}（启用状态取独立 state 文件，更新于正文最后修改时间）。
     */
    public java.util.List<SkillEntry> list(String userId) {
        Path root = ownerDir(userId);
        if (!java.nio.file.Files.isDirectory(root)) {
            return java.util.List.of();
        }
        try (java.util.stream.Stream<Path> dirs = java.nio.file.Files.list(root)) {
            return dirs.filter(java.nio.file.Files::isDirectory)
                    .filter(d -> d.getFileName().toString().matches("[a-z0-9_.-]{1,64}"))
                    .filter(d -> java.nio.file.Files.isRegularFile(d.resolve("SKILL.md")))
                    .map(d -> readEntry(userId, d.getFileName().toString(), d))
                    .filter(java.util.Objects::nonNull)
                    .sorted(java.util.Comparator.comparing(SkillEntry::name))
                    .toList();
        } catch (java.io.IOException e) {
            return java.util.List.of();
        }
    }

    /** 读取单个技能（任务 1.4 {@code load}）；不存在返回 null。 */
    public SkillEntry load(String userId, String name) {
        Path dir = skillDir(userId, name);
        if (!java.nio.file.Files.isDirectory(dir)
                || !java.nio.file.Files.isRegularFile(dir.resolve("SKILL.md"))) {
            return null;
        }
        return readEntry(userId, name, dir);
    }

    /**
     * 读取技能整目录为「相对路径 → 字节」文件集（fork 用）：含 SKILL.md 与资源子目录，
     * 供 fork 把全局技能原样复制到个人目录后经 {@link #saveAtomic} 原子落盘。
     */
    public java.util.LinkedHashMap<String, byte[]> readSkillFiles(String userId, String name) {
        Path dir = skillDir(userId, name);
        java.util.LinkedHashMap<String, byte[]> files = new java.util.LinkedHashMap<>();
        if (!java.nio.file.Files.isDirectory(dir)) {
            return files;
        }
        try (java.util.stream.Stream<Path> walk = java.nio.file.Files.walk(dir)) {
            walk.filter(java.nio.file.Files::isRegularFile).forEach(p -> {
                String rel = dir.relativize(p).toString().replace(java.io.File.separatorChar, '/');
                if (STATE_FILE.equals(rel)) {
                    return; // 启停状态文件属内部元数据，不作为资源暴露或随 fork 复制
                }
                try {
                    files.put(rel, java.nio.file.Files.readAllBytes(p));
                } catch (java.io.IOException ignored) {
                    // 单文件读取失败跳过，fork 尽量完整
                }
            });
        } catch (java.io.IOException ignored) {
            // 目录不可读返回已收集部分
        }
        return files;
    }

    private SkillEntry readEntry(String userId, String name, Path dir) {
        try {
            String rawSkill = java.nio.file.Files.readString(dir.resolve("SKILL.md"));
            // 与校验器同口径解析 frontmatter（name/description/version），取正文与描述
            String description = null;
            String version = null;
            String content = rawSkill;
            try {
                ParsedMarkdown parsed = MarkdownSkillParser.parse(rawSkill);
                Map<String, Object> meta = parsed.getMetadata();
                description = meta.get("description") == null ? null : String.valueOf(meta.get("description")).trim();
                Object v = meta.get("version");
                version = v == null ? null : String.valueOf(v).trim();
                content = parsed.getContent();
            } catch (RuntimeException ignored) {
                // frontmatter 解析失败不影响列表：正文原样返回，描述留空
            }
            Map<String, String> resources = new java.util.LinkedHashMap<>();
            List<String> resourcePaths = new java.util.ArrayList<>();
            try (java.util.stream.Stream<Path> walk = java.nio.file.Files.walk(dir)) {
                walk.filter(java.nio.file.Files::isRegularFile).forEach(p -> {
                    String rel = dir.relativize(p).toString().replace(java.io.File.separatorChar, '/');
                    if ("SKILL.md".equals(rel) || STATE_FILE.equals(rel)) {
                        return;
                    }
                    resourcePaths.add(rel);
                    try {
                        resources.put(rel, java.nio.file.Files.readString(p));
                    } catch (java.io.IOException ignored) {
                        // 单个资源不可读不影响列表
                    }
                });
            }
            long updatedAt;
            try {
                updatedAt = java.nio.file.Files.getLastModifiedTime(dir).toMillis();
            } catch (java.io.IOException e) {
                updatedAt = 0L;
            }
            return new SkillEntry(name, description, version, content, resources, resourcePaths,
                    isEnabled(userId, name), updatedAt, dir);
        } catch (java.io.IOException e) {
            return null;
        }
    }

    /**
     * 原子保存（任务 1.4）：全量文件写 {@code .tmp-<uuid>} 暂存目录后与旧目录原子交换。
     * 中途异常保留旧版本：暂存目录清理、旧目录不动。
     */
    public void saveAtomic(String userId, String name, Map<String, byte[]> files) {
        locks.runExclusive(lockOwner(userId), name, () -> {
            Path target = skillDir(userId, name);
            Path tmp = ownerDir(userId).resolve(".tmp-" + UUID.randomUUID());
            try {
                for (Map.Entry<String, byte[]> entry : files.entrySet()) {
                    Path out = tmp.resolve(entry.getKey()).toAbsolutePath().normalize();
                    // 二次 containment 校验：资源路径必须落在暂存根内，防相对路径注入
                    if (!out.startsWith(tmp.toAbsolutePath().normalize())) {
                        throw new IllegalArgumentException("SKILL_FILE_PATH_INVALID: 资源路径非法：" + entry.getKey());
                    }
                    Path parent = out.getParent();
                    if (parent != null) {
                        Files.createDirectories(parent);
                    }
                    Files.write(out, entry.getValue());
                }
                Path existing = target;
                if (Files.isDirectory(existing)) {
                    Path trashEntry = ownerDir(userId).resolve(".trash")
                            .resolve(name + "-" + System.currentTimeMillis());
                    Files.createDirectories(trashEntry.getParent());
                    Files.move(existing, trashEntry, StandardCopyOption.REPLACE_EXISTING);
                }
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                // 原子替换中途失败：清理暂存目录，旧版本原样保留
                deleteRecursivelyQuietly(tmp);
                throw new IllegalStateException("SKILL_SAVE_FAILED: 技能保存失败：" + name, e);
            } catch (IllegalArgumentException e) {
                // 资源路径注入：同样清理暂存目录，异常原样上抛供上层映射中文错误
                deleteRecursivelyQuietly(tmp);
                throw e;
            }
        });
    }

    /** 删除 = 移入 {@code .trash/<name>-<ts>}；trash 保留期由配置控制（默认 7 天）。 */
    public void moveToTrash(String userId, String name) {
        locks.runExclusive(lockOwner(userId), name, () -> {
            Path target = skillDir(userId, name);
            if (!Files.isDirectory(target)) {
                throw new IllegalArgumentException("SKILL_NOT_FOUND: 技能不存在：" + name);
            }
            try {
                Path trashEntry = ownerDir(userId).resolve(".trash")
                        .resolve(name + "-" + System.currentTimeMillis());
                Files.createDirectories(trashEntry.getParent());
                Files.move(target, trashEntry, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw new IllegalStateException("SKILL_DELETE_FAILED: 技能删除失败：" + name, e);
            }
        });
    }

    /** 从 trash 恢复：取该技能最新一条 trash 记录移回原目录。 */
    public boolean restoreFromTrash(String userId, String name) {
        Path trashRoot = ownerDir(userId).resolve(".trash");
        if (!Files.isDirectory(trashRoot)) {
            return false;
        }
        String prefix = name + "-";
        Path latest = findLatestTrashEntry(trashRoot, prefix);
        if (latest == null) {
            return false;
        }
        try {
            Files.move(latest, skillDir(userId, name), StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException e) {
            throw new IllegalStateException("SKILL_RESTORE_FAILED: 技能恢复失败：" + name, e);
        }
    }

    private Path findLatestTrashEntry(Path trashRoot, String prefix) {
        try (Stream<Path> entries = Files.list(trashRoot)) {
            return entries.filter(e -> e.getFileName().toString().startsWith(prefix))
                    .sorted(Comparator.reverseOrder())
                    .findFirst()
                    .orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    /** 写入启停状态（独立文件，不改写正文）。 */
    public void setEnabled(String userId, String name, boolean enabled) {
        locks.runExclusive(lockOwner(userId), name, () -> {
            Path state = skillDir(userId, name).resolve(STATE_FILE);
            if (!Files.isDirectory(state.getParent())) {
                throw new IllegalArgumentException("SKILL_NOT_FOUND: 技能不存在：" + name);
            }
            try {
                Files.writeString(state, enabled ? "" : "{\"enabled\":false}");
            } catch (IOException e) {
                throw new IllegalStateException("SKILL_STATE_FAILED: 技能启停状态写入失败：" + name, e);
            }
        });
    }

    /** 技能是否启用：无状态文件或文件为空视为启用。 */
    public boolean isEnabled(String userId, String name) {
        Path state = skillDir(userId, name).resolve(STATE_FILE);
        if (!Files.isRegularFile(state)) {
            return true;
        }
        try {
            return Files.readString(state).trim().isEmpty();
        } catch (IOException e) {
            return true;
        }
    }

    /** 启动清理（任务 1.4）：移除 {@code .tmp-*} 残留与超过保留期的 trash 条目。 */
    public void cleanTransient(String userId) {
        Path root = ownerDir(userId);
        if (!Files.isDirectory(root)) {
            return;
        }
        try (var entries = Files.list(root)) {
            entries.filter(e -> e.getFileName().toString().startsWith(".tmp-")).toList()
                    .forEach(this::deleteRecursivelyQuietly);
        } catch (IOException ignored) {
            // root 不可读时跳过清理
        }
        Path trashRoot = root.resolve(".trash");
        if (Files.isDirectory(trashRoot)) {
            long cutoff = System.currentTimeMillis() - userSkills().trashRetentionDays() * 86_400_000L;
            try (var entries = Files.list(trashRoot)) {
                entries.filter(Files::isDirectory).filter(e -> {
                    try {
                        return Files.getLastModifiedTime(e).toMillis() < cutoff;
                    } catch (IOException ex) {
                        return false;
                    }
                }).toList().forEach(this::deleteRecursivelyQuietly);
            } catch (IOException ignored) {
                // trash 枚举失败时跳过过期清理
            }
        }
    }

    void deleteRecursivelyQuietly(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root).sorted(Comparator.reverseOrder())) {
            walk.forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 单文件删除失败不阻断整体清理
                }
            });
        } catch (IOException ignored) {
            // 启动清理尽力而为
        }
    }

    /** 供 {@code @Component} 子类复用的锁引用。 */
    protected SkillLocks sharedLocks() {
        return locks;
    }
}
