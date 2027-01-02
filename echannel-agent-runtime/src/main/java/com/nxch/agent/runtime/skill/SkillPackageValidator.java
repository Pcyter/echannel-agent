package com.nxch.agent.runtime.skill;

import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.config.AgentProperties.UserSkills;
import io.agentscope.core.skill.util.MarkdownSkillParser;
import io.agentscope.core.skill.util.MarkdownSkillParser.ParsedMarkdown;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.regex.Pattern;

/**
 * 任务 2.1-2.3 技能包校验器（只读，零写副作用）。
 *
 * <p>frontmatter 解析复用框架 {@link MarkdownSkillParser}（与运行时仓库读取口径一致，
 * 名称/描述键固定为 {@code name}/{@code description}）；zip 走「预校验 → 逐条目
 * containment/配额/扩展名校验」三段式，产出相对路径→字节文件集，真正落盘由
 * {@link AbstractSkillStore#saveAtomic} 原子完成。失败一律返回中文错误码 + 面向用户说明。
 */
@Component
public final class SkillPackageValidator {

    /** 资源子目录白名单（与框架 SkillManageTool 口径对齐）。 */
    static final List<String> ALLOWED_SUBDIRS = List.of("scripts", "references", "assets");

    private static final Pattern DRIVE_LETTER = Pattern.compile("^[A-Za-z]:");

    private final AgentProperties properties;

    public SkillPackageValidator(AgentProperties properties) {
        this.properties = properties;
    }

    private UserSkills cfg() {
        return properties.userSkills();
    }

    // ---- 单 .md 上传（2.2）：技能名只取 frontmatter，文件名不作为来源；UTF-8 严格校验 ----

    /** 单 SKILL.md 校验与解析。 */
    public SkillValidationResult validateSingleMd(String fileName, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return reject("SKILL_EMPTY", "技能文件内容为空");
        }
        String text = strictUtf8(bytes);
        if (text == null) {
            return reject("SKILL_NOT_UTF8", "技能文件必须是 UTF-8 编码");
        }
        if (bytes.length > cfg().maxFileBytes()) {
            return reject("SKILL_FILE_TOO_LARGE", "技能文件超过 " + cfg().maxFileBytes() + " 字节上限");
        }
        return validateSkillContent(text, Map.of("SKILL.md", bytes), fileName);
    }

    private String strictUtf8(byte[] bytes) {
        try {
            java.nio.charset.CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /**
     * 技能正文 + 资源文件集 的通用校验（2.1）：frontmatter 必填 name/description，
     * 名称走 {@link SkillPathNormalizer#isLegalSkillName}，正文长度不超过配额，资源路径/扩展名白名单。
     */
    private SkillValidationResult validateSkillContent(String skillMdText, Map<String, byte[]> files, String refName) {
        ParsedMarkdown parsed;
        try {
            parsed = MarkdownSkillParser.parse(skillMdText);
        } catch (RuntimeException e) {
            return reject("SKILL_FRONTMATTER_INVALID", "SKILL.md frontmatter 解析失败");
        }
        Map<String, Object> metadata = parsed.getMetadata();
        String name = asString(metadata.get("name"));
        String description = asString(metadata.get("description"));
        if (name == null || name.isBlank()) {
            return reject("SKILL_NAME_MISSING", "SKILL.md frontmatter 缺少 name");
        }
        if (!SkillPathNormalizer.isLegalSkillName(name)) {
            return reject("SKILL_NAME_INVALID", "技能名仅允许小写字母、数字、下划线、中划线与点（1-64 字符）");
        }
        if (description == null || description.isBlank()) {
            return reject("SKILL_DESCRIPTION_MISSING", "SKILL.md frontmatter 缺少 description");
        }
        if (parsed.getContent().length() > cfg().maxSkillContentChars()) {
            return reject("SKILL_CONTENT_TOO_LARGE", "SKILL.md 正文超过 " + cfg().maxSkillContentChars() + " 字符上限");
        }
        Map<String, byte[]> normalized = normalizeResources(files);
        if (normalized == null) {
            return reject("SKILL_RESOURCE_INVALID", "技能资源文件路径或扩展名非法（" + refName + "）");
        }
        return SkillValidationResult.ok(name, description, normalized, parsed.getContent());
    }

    /**
     * 以「相对路径 → 字节」文件集为入口的整体校验（fork / write_file 后的全量落盘前校验）：
     * 根 SKILL.md 必须存在，frontmatter 与资源约束同包级校验。
     */
    public SkillValidationResult validateSkillFiles(Map<String, byte[]> files) {
        byte[] skillMd = files == null ? null : files.get("SKILL.md");
        if (skillMd == null) {
            return reject("SKILL_MISSING", "缺少根 SKILL.md");
        }
        String text = strictUtf8(skillMd);
        if (text == null) {
            return reject("SKILL_NOT_UTF8", "SKILL.md 必须是 UTF-8 编码");
        }
        return validateSkillContent(text, files, "files");
    }

    /** 资源相对路径归一与扩展名白/黑名单校验；非法返回 null。 */
    private Map<String, byte[]> normalizeResources(Map<String, byte[]> files) {
        Map<String, byte[]> out = new LinkedHashMap<>();
        UserSkills us = cfg();
        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            String rel = entry.getKey().replace('\\', '/');
            byte[] data = entry.getValue();
            if (data.length > us.maxFileBytes()) {
                return null;
            }
            if (!isAllowedResourcePath(rel)) {
                return null;
            }
            if (!extensionAllowed(extOf(rel), us.allowedExtensions(), us.blockedExtensions())) {
                return null;
            }
            out.put(rel, data);
        }
        if (!out.containsKey("SKILL.md")) {
            return null;
        }
        return out;
    }

    /** 根 SKILL.md 恰好一个 + 资源子目录白名单 + 拒绝绝对路径/盘符/.. 绕过/NUL/反斜杠。 */
    private boolean isAllowedResourcePath(String rel) {
        String p = rel.replace('\\', '/');
        if (p.isEmpty() || p.startsWith("/") || p.contains("\0") || p.contains("..")) {
            return false;
        }
        if (DRIVE_LETTER.matcher(p).find()) {
            return false; // 盘符（a:/...）
        }
        if (p.equals("SKILL.md")) {
            return true;
        }
        int slash = p.indexOf('/');
        if (slash <= 0) {
            return false; // 根目录只允许 SKILL.md
        }
        return ALLOWED_SUBDIRS.contains(p.substring(0, slash));
    }

    /**
     * 单资源路径 + 扩展名校验（公开：供 {@code user_skill_manage} 的 write_file/remove_file 动作使用），
     * 与包级校验同一口径；非法返回中文错误信息，合法返回 null。
     */
    public String checkResourcePath(String rel) {
        String p = rel == null ? "" : rel.replace('\\', '/');
        if (!isAllowedResourcePath(p)) {
            return "SKILL_RESOURCE_INVALID: 资源路径非法，仅允许 SKILL.md 与 scripts/references/assets 子目录下的相对路径";
        }
        UserSkills us = cfg();
        if (!extensionAllowed(extOf(p), us.allowedExtensions(), us.blockedExtensions())) {
            return "SKILL_EXT_BLOCKED: 该文件类型被禁止（" + p + "）";
        }
        return null;
    }

    static boolean extensionAllowed(String extension, List<String> allowed, List<String> blocked) {
        if (extension == null || extension.isEmpty()) {
            return true;
        }
        String e = extension.toLowerCase(Locale.ROOT);
        if (!e.startsWith(".")) {
            e = "." + e;
        }
        if (blocked.contains(e)) {
            return false;
        }
        return allowed.isEmpty() || allowed.contains(e);
    }

    // ---- zip 上传（2.3）：预校验 → 逐条目 containment/配额/扩展名校验，产出文件集 ----

    /**
     * zip 技能包校验：先做轻量预校验（包大小/条目数上限），再流式逐条解压到内存并校验。
     * 解压目标不落盘（内存文件集），真正写由 store 原子完成，天然无 zip-slip 落地风险；
     * 单条目 1MB、总解压 50MB、条目 200、危险扩展名、路径穿越全部在此拒绝。
     */
    public SkillValidationResult validateZip(byte[] archive) {
        if (archive == null || archive.length == 0) {
            return reject("SKILL_ZIP_EMPTY", "压缩包内容为空");
        }
        if (archive.length > cfg().maxArchiveBytes()) {
            return reject("SKILL_ZIP_TOO_LARGE", "压缩包超过 " + cfg().maxArchiveBytes() + " 字节上限");
        }
        UserSkills us = cfg();
        Map<String, byte[]> collected = new LinkedHashMap<>();
        int entryCount = 0;
        long totalUncompressed = 0;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > us.maxEntriesPerArchive()) {
                    return reject("SKILL_ZIP_TOO_MANY_ENTRIES", "压缩包条目超过 " + us.maxEntriesPerArchive() + " 上限");
                }
                String rel = entry.getName().replace('\\', '/');
                // 条目级 containment：拒绝目录项、绝对路径、盘符、.. 与 NUL
                if (entry.isDirectory()) {
                    continue;
                }
                if (!isAllowedResourcePath(rel)) {
                    return reject("SKILL_ZIP_BAD_PATH", "压缩包内存在非法路径条目");
                }
                byte[] data = new byte[0];
                int maxFile = us.maxFileBytes();
                long cap = us.maxArchiveUncompressedBytes();
                // 流式读取并限额：单文件 1MB、总量 50MB（防 zip 炸弹高压缩比小文件）
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read;
                while ((read = zis.read(chunk)) != -1) {
                    int len = buffer.size() + read;
                    if (read > 0 && len > maxFile) {
                        return reject("SKILL_ZIP_ENTRY_TOO_LARGE", "单文件超过 " + maxFile + " 字节上限");
                    }
                    totalUncompressed += read;
                    if (totalUncompressed > cap) {
                        return reject("SKILL_ZIP_UNCOMPRESSED_TOO_LARGE",
                                "解压后总量超过 " + cap + " 字节上限");
                    }
                    buffer.write(chunk, 0, read);
                    data = buffer.toByteArray();
                }
                if (extOf(rel) != null && !extensionAllowed(extOf(rel), us.allowedExtensions(), us.blockedExtensions())) {
                    return reject("SKILL_ZIP_BLOCKED_EXT", "压缩包包含被禁止的文件类型（" + rel + "）");
                }
                collected.put(rel, data);
            }
        } catch (IOException e) {
            return reject("SKILL_ZIP_INVALID", "压缩包解析失败，文件可能已损坏");
        }
        if (collected.size() == 0) {
            return reject("SKILL_ZIP_EMPTY", "压缩包内没有可用文件");
        }
        if (!collected.containsKey("SKILL.md")) {
            return reject("SKILL_ZIP_MISSING_SKILL", "压缩包缺少根 SKILL.md");
        }
        String skillText = strictUtf8(collected.get("SKILL.md"));
        if (skillText == null) {
            return reject("SKILL_NOT_UTF8", "SKILL.md 必须是 UTF-8 编码");
        }
        return validateSkillContent(skillText, collected, "zip");
    }

    // ---- 公共小工具 ----

    private static SkillValidationResult reject(String code, String message) {
        return SkillValidationResult.reject(code + ": " + message, code);
    }

    private static String extOf(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        int slash = Math.max(lower.lastIndexOf('/'), lower.lastIndexOf('\\'));
        if (dot < 0 || (slash > dot)) {
            return "";
        }
        return lower.substring(dot);
    }

    private static String asString(Object o) {
        return o == null ? null : String.valueOf(o).trim();
    }
}
