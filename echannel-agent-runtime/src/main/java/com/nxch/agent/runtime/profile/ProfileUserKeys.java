package com.nxch.agent.runtime.profile;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * 画像用户标识归一与 Redis key 映射。
 *
 * <p>Redis key 只包含前缀与 SHA-256 摘要，避免原始 userId 中的冒号、空白、中文或异常字符破坏 key 结构；
 * 同一用户的映射稳定，不同用户碰撞概率可忽略。</p>
 */
public final class ProfileUserKeys {

    public static final String ANONYMOUS = "anonymous";

    private ProfileUserKeys() {
    }

    public static String normalize(String userId) {
        if (userId == null || userId.isBlank()) {
            return ANONYMOUS;
        }
        return userId.trim();
    }

    public static boolean isAnonymous(String userId) {
        String normalized = normalize(userId);
        return ANONYMOUS.equalsIgnoreCase(normalized) || "unknown".equalsIgnoreCase(normalized);
    }

    public static String redisSuffix(String userId) {
        String normalized = normalize(userId);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(normalized.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    public static String redisKey(String prefix, String userId) {
        String safePrefix = prefix == null || prefix.isBlank()
                ? "nxch:agent:user-profile:"
                : (prefix.endsWith(":") ? prefix : prefix + ":");
        return safePrefix + redisSuffix(userId).toLowerCase(Locale.ROOT);
    }
}
