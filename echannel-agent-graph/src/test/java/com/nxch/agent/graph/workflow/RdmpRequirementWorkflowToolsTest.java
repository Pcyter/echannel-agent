package com.nxch.agent.graph.workflow;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * RDMP 数据面适配器：按编号定位、按版本流转、创建需求并写意见，以及「不存在」与「不可达」的区分。
 */
class RdmpRequirementWorkflowToolsTest {

    private HttpServer server;
    private RdmpRequirementWorkflowTools tools;
    private final Map<String, String> responses = new ConcurrentHashMap<>();
    private final Map<String, Integer> statuses = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
        tools = new RdmpRequirementWorkflowTools(
                "http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofSeconds(5), "workflow-agent");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getQuery();
        String key = exchange.getRequestMethod() + " " + path;
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(key + "?" + (query == null ? "" : query) + "#" + body
                + "|user=" + exchange.getRequestHeaders().getFirst("X-User-Id"));
        String response = responses.getOrDefault(key, "{\"code\":1001,\"message\":\"not found\"}");
        int status = statuses.getOrDefault(key, 200);
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String record(long id, String reqCode, String status, int version) {
        return "{\"id\":" + id + ",\"reqCode\":\"" + reqCode + "\",\"title\":\"标题\",\"status\":\"" + status
                + "\",\"version\":" + version + "}";
    }

    @Test
    @DisplayName("按编号精确命中已有需求，返回标识/状态/版本")
    void precheckFindsByReqCode() {
        responses.put("GET /api/v1/requirements",
                "{\"code\":0,\"message\":\"ok\",\"data\":{\"total\":1,\"records\":[" + record(263, "REQ-20261227-0066", "REVIEWING", 2) + "]}}");

        RequirementWorkflowTools.ExistingRequirement existing = tools.precheckExisting(
                new RequirementWorkflowTools.PrecheckCommand(null, "REQ-20261227-0066", "trace-1", "u-1"));

        assertThat(existing).isNotNull();
        assertThat(existing.requirementId()).isEqualTo("263");
        assertThat(existing.status()).isEqualTo("REVIEWING");
        assertThat(existing.version()).isEqualTo(2);
        assertThat(requests.get(0)).contains("user=u-1").contains("reqCode=REQ-20261227-0066");
    }

    @Test
    @DisplayName("编号不存在返回 null（与不可达区分），不让流程误判为可评审")
    void precheckMissingReturnsNull() {
        responses.put("GET /api/v1/requirements", "{\"code\":0,\"message\":\"ok\",\"data\":{\"total\":0,\"records\":[]}}");

        assertThat(tools.precheckExisting(
                new RequirementWorkflowTools.PrecheckCommand(null, "REQ-NOT-EXIST", "trace-1", "u-1"))).isNull();
    }

    @Test
    @DisplayName("数据面返回 500 时抛异常，调用方按失败处理而不是「没有找到」")
    void precheckTransportFailureThrows() {
        statuses.put("GET /api/v1/requirements", 500);
        responses.put("GET /api/v1/requirements", "{}");

        assertThatThrownBy(() -> tools.precheckExisting(
                new RequirementWorkflowTools.PrecheckCommand(null, "REQ-20261227-0066", "trace-1", "u-1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("需求平台暂不可用");
    }

    @Test
    @DisplayName("流转按版本与操作人提交，返回新状态与新版本")
    void transitionPostsVersionAndUser() {
        responses.put("POST /api/v1/requirements/263/transitions",
                "{\"code\":0,\"message\":\"ok\",\"data\":" + record(263, "REQ-20261227-0066", "SCHEDULED", 3) + "}");

        RequirementWorkflowTools.TransitionResult result = tools.transitionExisting(
                new RequirementWorkflowTools.TransitionCommand("wf-1", "263", "REQ-20261227-0066",
                        "approve", "同意进入排期", 2, "trace-1", "e2e-reviewer"));

        assertThat(result.status()).isEqualTo("SCHEDULED");
        assertThat(result.version()).isEqualTo(3);
        assertThat(requests.get(0))
                .contains("\"action\":\"approve\"")
                .contains("\"version\":2")
                .contains("user=e2e-reviewer");
    }

    @Test
    @DisplayName("流转业务错误（如非审批人）向上抛业务异常，不透传为成功")
    void transitionBusinessErrorThrows() {
        responses.put("POST /api/v1/requirements/263/transitions",
                "{\"code\":1008,\"message\":\"仅审批人可执行\"}");

        assertThatThrownBy(() -> tools.transitionExisting(
                new RequirementWorkflowTools.TransitionCommand("wf-1", "263", "REQ-20261227-0066",
                        "approve", "同意", 2, "trace-1", "u-1")))
                .isInstanceOf(RdmpRequirementWorkflowTools.RdmpBusinessException.class)
                .hasMessageContaining("仅审批人");
    }

    @Test
    @DisplayName("落库创建需求并写审批意见，返回需求编号")
    void persistCreatesRequirementAndOpinion() {
        responses.put("POST /api/v1/requirements",
                "{\"code\":0,\"message\":\"ok\",\"data\":" + record(300, "REQ-20261227-0100", "DRAFT", 1) + "}");
        responses.put("POST /api/v1/requirements/300/comments", "{\"code\":0,\"message\":\"ok\",\"data\":null}");

        RequirementWorkflowTools.PersistedRequirement persisted = tools.persistRequirement(
                new RequirementWorkflowTools.PersistCommand("wf-new-1", "标题", "描述", "P1", "分析结论",
                        "审批意见", "trace-1", "u-1"));

        assertThat(persisted.requirementId()).isEqualTo("REQ-20261227-0100");
        assertThat(requests).hasSize(2);
        assertThat(requests.get(1)).contains("POST /api/v1/requirements/300/comments").contains("审批意见");
    }
}
