package com.nxch.agent.runtime.skill;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * 技能目录身份段归一（任务 1.3）：userId 与技能名的路径段安全化，防路径穿越。
 * 思路沿用 {@code HarnessAgentFactory.safeSegment}：
 * <ul>
 *   <li>短输入 Base64URL 编码（≤160 字符）；长输入回退 SHA-256 十六进制摘要；</li>
 *   <li>编码产物只含 [A-Za-z0-9_-]，天然规避 Windows 非法字符、`.`/`..` 与空值；</li>
 *   <li>空/纯空白输入按 fallback 兜底（anonymous），但技能<b>写入</b>拒绝 anonymous（见 {@link #isAnonymous}）。</li>
 * </ul>
 * 技能名在写入前还须过 {@link #SKILL_NAME_PATTERN} 白名单校验（frontmatter name 口径，单测固定），
 * 归一仅用于目录命名，不放宽校验口径。
 */
public final class SkillPathNormalizer {

    /** 匿名身份段：空值/空白 userId 归一结果。 */
    public static final String ANONYMOUS = "anonymous";

    /** 技能名白名单：小写字母/数字/下划线/中划线/点，1–64 字符（与 frontmatter name 口径一致，单测固定）。 */
    public static final Pattern SKILL_NAME_PATTERN = Pattern.compile("^[a-z0-9_.-]{1,64}$");

    private static final int BASE64_MAX_LENGTH = 160;

    private SkillPathNormalizer() {
    }

    /** 身份段归一为路径安全段；null/空白按 fallback 兜底。 */
    public static String safeSegment(String value, String fallback) {
        String raw = value == null || value.isBlank() ? fallback : value.trim();
        String encoded = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if (encoded.length() <= BASE64_MAX_LENGTH) {
            return encoded;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** userId 归一：空值兜底为 anonymous。 */
    public static String safeUserId(String userId) {
        return safeSegment(userId, ANONYMOUS);
    }

    /** 是否匿名身份（技能写入须拒绝，避免多用户共享 anonymous 目录造成越权覆盖）。 */
    public static boolean isAnonymous(String userId) {
        return userId == null || userId.isBlank() || ANONYMOUS.equals(userId);
    }

    /** 技能名是否合法：非空白且匹配白名单（小写口径，大写视为非法，不做静默改名）。 */
    public static boolean isLegalSkillName(String name) {
        return name != null && SKILL_NAME_PATTERN.matcher(name).matches();
    }

    /**
     * 技能名校验（任务 1.3）：trim 后按白名单校验，通过则返回可安全用于目录名的原名
     * （白名单 {@code [a-z0-9_.-]{1,64}} 已排除路径分隔符、Windows 非法字符与 {@code .}/{@code ..}，
     * 目录名直接可读便于审计，无需再编码）；非法名抛 {@link IllegalArgumentException} 供上层映射中文错误。
     */
    public static String safeSkillName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("SKILL_NAME_EMPTY: 技能名不能为空");
        }
        String trimmed = name.trim();
        if (!isLegalSkillName(trimmed)) {
            throw new IllegalArgumentException(
                    "SKILL_NAME_INVALID: 技能名仅允许小写字母、数字、下划线、中划线与点（1-64 字符）");
        }
        return trimmed;
    }
}
