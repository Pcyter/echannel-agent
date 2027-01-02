package com.nxch.agent.core.model;

import java.util.List;
import java.util.Locale;

/**
 * 管理端维护的一条模型接入配置。
 *
 * <p>凭证仅用于构造通道，禁止整对象打印或随列表/审计回显；{@link #sanitized()} 给出可安全外发的视图。</p>
 */
public record ModelEntry(
        String id,
        String name,
        String protocol,
        String baseUrl,
        String model,
        String credential,
        String authStyle,
        boolean strictOutput,
        boolean supportsMultimodal,
        long connectTimeoutMs,
        long readTimeoutMs,
        List<String> roles,
        boolean enabled
) {

    public static final String PROTOCOL_OPENAI = "OPENAI_COMPATIBLE";
    public static final String PROTOCOL_ANTHROPIC = "ANTHROPIC_MESSAGES";
    public static final String PROTOCOL_OLLAMA = "OLLAMA";

    public static final String ROLE_VISION = "VISION";
    public static final String ROLE_REASONING = "REASONING";
    public static final String ROLE_LIGHTWEIGHT = "LIGHTWEIGHT";
    public static final String ROLE_FALLBACK = "FALLBACK";

    public ModelEntry {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("模型条目标识不能为空");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("模型名称不能为空");
        }
        protocol = protocol == null ? "" : protocol.trim().toUpperCase(Locale.ROOT);
        if (!PROTOCOL_OPENAI.equals(protocol) && !PROTOCOL_ANTHROPIC.equals(protocol)
                && !PROTOCOL_OLLAMA.equals(protocol)) {
            throw new IllegalArgumentException("不支持的模型协议: " + protocol);
        }
        baseUrl = baseUrl == null ? "" : baseUrl.trim();
        if (!PROTOCOL_OLLAMA.equals(protocol) && baseUrl.isEmpty()) {
            throw new IllegalArgumentException("模型端点不能为空");
        }
        model = model == null ? "" : model.trim();
        if (model.isEmpty()) {
            throw new IllegalArgumentException("模型标识不能为空");
        }
        credential = credential == null ? "" : credential.trim();
        authStyle = authStyle == null || authStyle.isBlank() ? "BEARER" : authStyle.trim().toUpperCase(Locale.ROOT);
        connectTimeoutMs = connectTimeoutMs > 0 ? connectTimeoutMs : ModelHttpClientPolicy.DEFAULT_CONNECT_TIMEOUT_MS;
        readTimeoutMs = readTimeoutMs > 0 ? readTimeoutMs : ModelHttpClientPolicy.DEFAULT_READ_TIMEOUT_MS;
        roles = roles == null ? List.of() : List.copyOf(roles.stream()
                .filter(r -> r != null && !r.isBlank())
                .map(r -> r.trim().toUpperCase(Locale.ROOT))
                .toList());
    }

    /** 解析凭证：支持 {@code ${ENV_VAR}} 引用环境变量，避免在配置文件中落明文。 */
    public String resolvedCredential() {
        if (credential.startsWith("${") && credential.endsWith("}")) {
            String envName = credential.substring(2, credential.length() - 1).trim();
            String value = System.getenv(envName);
            return value == null ? "" : value.trim();
        }
        return credential;
    }

    public boolean hasCredential() {
        return !resolvedCredential().isEmpty();
    }

    /** 仅含掩码状态的安全视图，供列表、详情与审计使用。 */
    public SafeView sanitized() {
        String raw = resolvedCredential();
        String mask = raw.isEmpty() ? "未配置"
                : "已配置" + (raw.length() > 4 ? "（尾号 " + raw.substring(raw.length() - 4) + "）" : "");
        return new SafeView(id, name, protocol, baseUrl, model, authStyle, strictOutput,
                supportsMultimodal, connectTimeoutMs, readTimeoutMs, roles, enabled, mask,
                credential.startsWith("${") ? credential : "");
    }

    public record SafeView(
            String id,
            String name,
            String protocol,
            String baseUrl,
            String model,
            String authStyle,
            boolean strictOutput,
            boolean supportsMultimodal,
            long connectTimeoutMs,
            long readTimeoutMs,
            List<String> roles,
            boolean enabled,
            String credentialStatus,
            String credentialEnvRef
    ) {
    }
}
