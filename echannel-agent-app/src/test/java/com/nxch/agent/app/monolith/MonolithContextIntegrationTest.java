package com.nxch.agent.app.monolith;

import com.nxch.agent.core.a2a.A2aClient;
import com.nxch.agent.core.a2a.HttpJsonRpcA2aClient;
import com.nxch.agent.graph.workflow.RequirementWorkflowTools;
import com.nxch.agent.runtime.rdmp.HttpRdmpClient;
import com.nxch.agent.runtime.rdmp.RdmpClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 模块化单体上下文与统一入口集成测试：单进程装配、旧前缀分发、A2A/AG-UI 端点、限流与链路头。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "gateway.rate-limit.capacity=10",
        "gateway.rate-limit.refill-per-second=0.0001",
        "gateway.rate-limit.log-max-per-second=100",
        "graph.checkpoint.type=memory",
        "agent.a2a.task-store-dir="
})
@ActiveProfiles("local")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MonolithContextIntegrationTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    @Autowired
    ApplicationContext context;

    private record Resp(int status, String body, String traceHeader) {
    }

    private Resp exchange(String method, String path, String body, String... headers) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json");
        for (int i = 0; i + 1 < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        if ("GET".equals(method)) {
            builder.GET();
        } else {
            builder.method(method, HttpRequest.BodyPublishers.ofString(body == null ? "{}" : body));
        }
        HttpResponse<String> response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return new Resp(response.statusCode(), response.body(),
                response.headers().firstValue("X-Trace-Id").orElse(null));
    }

    private Resp get(String path, String... headers) throws Exception {
        return exchange("GET", path, null, headers);
    }

    private Resp post(String path, String body, String... headers) throws Exception {
        return exchange("POST", path, body, headers);
    }

    @Test
    @Order(1)
    @DisplayName("单体上下文加载：不出现 Bean 冲突且进程内实现生效")
    void monolithContextLoadsWithInProcessBeans() {
        assertThat(context.getBean(MonolithEntryFilter.class)).isNotNull();
        assertThat(context.getBean(RdmpClient.class)).isInstanceOf(InProcessRdmpClient.class);
        assertThat(context.getBean(A2aClient.class)).isInstanceOf(InProcessRuntimeA2aClient.class);
        assertThat(context.getBean(RequirementWorkflowTools.class))
                .isInstanceOf(InProcessRequirementWorkflowTools.class);
        assertThat(context.containsBean("rdmpGlobalExceptionHandler")).isTrue();
        assertThat(context.containsBean("globalExceptionHandler")).isTrue();
    }

    @Test
    @Order(2)
    @DisplayName("旧前缀入口分发、协议端点与新前缀 AgentCard 可达")
    void prefixEndpointsAndProtocolsAreReachable() throws Exception {
        Resp health = get("/actuator/health");
        assertThat(health.status()).isEqualTo(200);
        assertThat(health.body()).contains("\"status\":\"UP\"");

        Resp tools = get("/api/agent/api/v1/admin/tools", "X-Trace-Id", "mono-trace-42",
                "X-User-Id", "tester");
        assertThat(tools.status()).isEqualTo(200);
        assertThat(tools.body()).contains("\"code\":0");
        assertThat(tools.traceHeader()).isEqualTo("mono-trace-42");

        Resp graphCard = get("/api/graph/.well-known/agent-card.json");
        assertThat(graphCard.status()).isEqualTo(200);
        assertThat(graphCard.body()).contains("echannel-agent-graph",
                "http://localhost:8080/api/graph/a2a");

        Resp diagram = get("/api/graph/api/v1/workflows/debug/diagram?type=mermaid");
        assertThat(diagram.status()).isEqualTo(200);

        Resp runtimeCard = get("/api/runtime/.well-known/agent-card.json");
        assertThat(runtimeCard.status()).isEqualTo(200);
        assertThat(runtimeCard.body()).contains("echannel-agent-runtime",
                "http://localhost:8080/api/runtime/a2a");

        Resp runtimeA2a = post("/api/runtime/a2a",
                "{\"jsonrpc\":\"2.0\",\"id\":\"1\",\"method\":\"SendMessage\",\"params\":{}}");
        assertThat(runtimeA2a.status()).isEqualTo(200);
        assertThat(runtimeA2a.body()).contains("缺少调用方身份标识");

        Resp graphA2a = post("/api/graph/a2a",
                "{\"jsonrpc\":\"2.0\",\"id\":\"1\",\"method\":\"SendMessage\",\"params\":{}}");
        assertThat(graphA2a.status()).isEqualTo(200);
        assertThat(graphA2a.body()).contains("缺少调用方身份标识");

        Resp agui = post("/api/runtime/agui", """
                {"threadId":"thread-mono","runId":"run-mono","message":"",
                 "resume":[{"interruptId":"i-1","decision":"REJECT","opinion":""}],"value":{}}
                """, "Accept", "text/event-stream");
        assertThat(agui.status()).isEqualTo(200);
        assertThat(agui.body()).contains("RUN_FINISHED");
    }

    @Test
    @Order(3)
    @DisplayName("三前缀共用令牌桶：超限返回 429 且不进入业务；rdmp 与运维接口豁免，未命中返回 404")
    void rateLimitAndFallbacks() throws Exception {
        List<Integer> statuses = new ArrayList<>();
        Resp rejected = null;
        for (int i = 0; i < 10; i++) {
            Resp resp = get("/api/agent/api/v1/admin/tools", "X-Trace-Id", "rl-trace-" + i);
            statuses.add(resp.status());
            if (resp.status() == 429 && rejected == null) {
                rejected = resp;
                assertThat(resp.traceHeader()).isEqualTo("rl-trace-" + i);
                assertThat(resp.body()).contains("\"code\":4290", "请求过于频繁",
                        "\"traceId\":\"rl-trace-" + i + "\"");
            }
        }
        assertThat(statuses).contains(200, 429);

        assertThat(get("/api/graph/.well-known/agent-card.json").status()).isEqualTo(429);
        assertThat(get("/api/rdmp/actuator/health").status()).isEqualTo(200);
        assertThat(get("/actuator/health").status()).isEqualTo(200);
        assertThat(get("/api/unknown/api/v1/x").status()).isEqualTo(404);
        assertThat(rejected).isNotNull();
    }
}
