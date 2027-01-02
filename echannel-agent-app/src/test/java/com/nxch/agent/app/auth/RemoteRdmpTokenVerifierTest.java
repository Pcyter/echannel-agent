package com.nxch.agent.app.auth;

import com.nxch.agent.common.auth.AuthContext;
import com.nxch.agent.runtime.config.RdmpProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 任务 4b.1/4b.3：真实 HTTP 联调 rdmp {@code GET /api/v1/auth/me}。
 * 覆盖 Boot 4.2 HTTP converter 响应反序列化（不能用 Jackson 2 JsonNode）与 30s Principal 缓存。
 */
class RemoteRdmpTokenVerifierTest {

    @Test
    void verifiesBearerAgainstRdmpMeAndCachesPrincipal() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger hits = new AtomicInteger();
        server.createContext("/api/v1/auth/me", exchange -> {
            hits.incrementAndGet();
            byte[] bytes = ("{\"code\":0,\"message\":\"ok\",\"data\":{\"username\":\"admin\","
                    + "\"displayName\":\"管理员\",\"role\":\"ADMIN\",\"mustChangePassword\":false},"
                    + "\"traceId\":\"trace-test\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            RdmpProperties props = new RdmpProperties();
            props.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            RemoteRdmpTokenVerifier verifier = new RemoteRdmpTokenVerifier(props);

            AuthContext.Principal principal = verifier.verifyBearer("valid-token", false);
            assertThat(principal).isNotNull();
            assertThat(principal.username()).isEqualTo("admin");
            assertThat(principal.role()).isEqualTo("ADMIN");
            assertThat(verifier.verifyBearer("valid-token", false)).isSameAs(principal);
            assertThat(hits.get()).isEqualTo(1);

            // 登出绕过缓存；rdmp 返回非 0 信封时默认拒绝
            assertThat(verifier.verifyBearer("valid-token", true)).isNotNull();
            assertThat(hits.get()).isEqualTo(2);
        } finally {
            server.stop(0);
        }
    }
}
