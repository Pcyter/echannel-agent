package com.nxch.agent.app.auth;

import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.common.auth.AuthContext;
import com.nxch.agent.common.auth.TokenVerifier;
import com.nxch.agent.runtime.config.RdmpProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * app 侧 {@link TokenVerifier}：经 rdmp REST（{@code GET /api/v1/auth/me}）校验 Bearer，
 * 解析出含 role 的 Principal（4b.1/4b.3）。失败、超时或 rdmp 不可用一律默认拒绝（返回 null）。
 *
 * <p>Principal 按 token 摘要短 TTL 缓存 30 秒（design D9）：admin 界面连续操作不必每请求打一次
 * rdmp；缓存键为 token 的 SHA-256 摘要，不落 Token 原值（A6 红线 6）。登出请求绕过缓存。</p>
 */
@Slf4j
@Component
public class RemoteRdmpTokenVerifier implements TokenVerifier {

    /** 缓存 TTL（毫秒）：rdmp 侧撤销会话最多延迟 30s 生效，属可接受窗口。 */
    static final long CACHE_TTL_MS = 30_000L;

    private final RestClient rest;
    private final ConcurrentHashMap<String, CachedPrincipal> cache = new ConcurrentHashMap<>();

    public RemoteRdmpTokenVerifier(RdmpProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.getConnectTimeoutMs());
        factory.setReadTimeout(props.getReadTimeoutMs());
        this.rest = RestClient.builder()
                .baseUrl(props.getBaseUrl())
                .requestFactory(factory)
                .build();
    }

    private record CachedPrincipal(AuthContext.Principal principal, long expireAt) {
    }

    @Override
    public AuthContext.Principal verifyBearer(String token, boolean logout) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String cacheKey = sha256(token);
        if (!logout) {
            CachedPrincipal cached = cache.get(cacheKey);
            if (cached != null && cached.expireAt() > System.currentTimeMillis()) {
                return cached.principal();
            }
        }
        AuthContext.Principal principal = fetchPrincipal(token);
        if (principal == null) {
            // 校验失败不缓存否定结果：rdmp 短暂不可用时不把临时失败放大成 30s 全拒
            cache.remove(cacheKey);
            return null;
        }
        cache.put(cacheKey, new CachedPrincipal(principal, System.currentTimeMillis() + CACHE_TTL_MS));
        return principal;
    }

    /** 调 rdmp /api/v1/auth/me 解析 Principal；非 0 信封、401、网络异常一律 null（默认拒绝）。 */
    private AuthContext.Principal fetchPrincipal(String token) {
        try {
            // 用标准 Map 接收而非 Jackson 2 JsonNode：Boot 4.2 HTTP converter 使用 tools.jackson 3，
            // 声明 com.fasterxml.jackson.databind.JsonNode 会触发 HttpMessageConversionException（真实联调发现）
            ApiResponse<Map<String, Object>> response = rest.get()
                    .uri("/api/v1/auth/me")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {
                    });
            if (response == null || response.code() != 0 || response.data() == null) {
                return null;
            }
            Map<String, Object> user = response.data();
            String username = asText(user.get("username"));
            String role = asText(user.get("role"));
            if (username == null || role == null) {
                return null;
            }
            return new AuthContext.Principal(null, null, username, role,
                    Boolean.TRUE.equals(user.get("mustChangePassword")), false);
        } catch (Exception e) {
            // rdmp 不可用/超时：默认拒绝；只记类别不记 Token
            log.warn("admin.auth.upstream_unavailable reason={}", e.getClass().getSimpleName());
            return null;
        }
    }

    private static String asText(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
