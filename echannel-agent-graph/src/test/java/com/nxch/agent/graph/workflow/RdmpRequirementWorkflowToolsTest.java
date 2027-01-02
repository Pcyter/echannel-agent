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
    private final List<String> receivedTokens = new CopyOnWriteArrayList<>();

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
        receivedTokens.add(exchange.getRequestHeaders().getFirst("X-Internal-Token"));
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
    @DisplayName("内部服务凭证按配置发送并保留终端用户标识")
    void internalTokenIsSentWhenConfigured() {
        responses.put("GET /api/v1/requirements",
                "{\"code\":0,\"message\":\"ok\",\"data\":{\"total\":0,\"records\":[]}}");
        assertThat(tools.findSimilarRequirements("登录")).isEmpty();
        assertThat(receivedTokens).containsExactly((String) null);

        receivedTokens.clear();
        requests.clear();
        RdmpRequirementWorkflowTools secured = new RdmpRequirementWorkflowTools(
                "http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofSeconds(5),
                "workflow-agent", "submit-review", "graph-secret");
        assertThat(secured.findSimilarRequirements("登录")).isEmpty();
        assertThat(receivedTokens).containsExactly("graph-secret");
        assertThat(requests.get(0)).contains("|user=workflow-agent");
    }

    @Test
    @DisplayName("认证/授权错误码保留业务码与 traceId，宽松查询也不吞成不存在")
    void authErrorCodesAreNeverSwallowedAsNotFound() {
        int[] codes = {1013, 1015, 1016};
        for (int code : codes) {
            responses.put("GET /api/v1/requirements",
                    "{\"code\":" + code + ",\"message\":\"请按提示处理\",\"data\":null,\"traceId\":\"tr-graph-" + code + "\"}");
            assertThatThrownBy(() -> tools.precheckExisting(
                    new RequirementWorkflowTools.PrecheckCommand(null, "REQ-20261227-0066", "trace-call", "u-1")))
                    .isInstanceOf(RdmpRequirementWorkflowTools.RdmpBusinessException.class)
                    .hasMessageContaining("请按提示处理")
                    .satisfies(e -> {
                        RdmpRequirementWorkflowTools.RdmpBusinessException business =
                                (RdmpRequirementWorkflowTools.RdmpBusinessException) e;
                        assertThat(business.code()).isEqualTo(code);
                        assertThat(business.traceId()).isEqualTo("tr-graph-" + code);
                    });
        }
    }

    @Test
    @DisplayName("非 JSON 的 401/403 归一为 1013/1016，不提示不存在或不可达")
    void nonJsonUnauthorizedIsNormalized() {
        statuses.put("GET /api/v1/requirements", 401);
        responses.put("GET /api/v1/requirements", "<html>proxy unauthorized secret-body</html>");

        assertThatThrownBy(() -> tools.precheckExisting(
                new RequirementWorkflowTools.PrecheckCommand(null, "REQ-20261227-0066", "trace-jsonless", "u-1")))
                .isInstanceOf(RdmpRequirementWorkflowTools.RdmpBusinessException.class)
                .hasMessageNotContaining("secret-body")
                .satisfies(e -> {
                    RdmpRequirementWorkflowTools.RdmpBusinessException business =
                            (RdmpRequirementWorkflowTools.RdmpBusinessException) e;
                    assertThat(business.code()).isEqualTo(1013);
                    assertThat(business.traceId()).isEqualTo("trace-jsonless");
                });

        statuses.put("POST /api/v1/requirements/263/transitions", 403);
        responses.put("POST /api/v1/requirements/263/transitions", "");
        assertThatThrownBy(() -> tools.transitionExisting(
                new RequirementWorkflowTools.TransitionCommand("wf-1", "263", "REQ-20261227-0066",
                        "approve", "同意", 2, "trace-403", "u-1")))
                .isInstanceOf(RdmpRequirementWorkflowTools.RdmpBusinessException.class)
                .satisfies(e -> assertThat(
                        ((RdmpRequirementWorkflowTools.RdmpBusinessException) e).code()).isEqualTo(1016));
    }

    @Test
    @DisplayName("所有写请求同样携带内部服务凭证")
    void internalTokenIsSentOnWriteRequests() {
        responses.put("POST /api/v1/requirements",
                "{\"code\":0,\"message\":\"ok\",\"data\":" + record(305, "REQ-20261227-0105", "DRAFT", 1) + "}");
        RdmpRequirementWorkflowTools secured = new RdmpRequirementWorkflowTools(
                "http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofSeconds(5),
                "workflow-agent", "none", "graph-secret");

        secured.persistRequirement(new RequirementWorkflowTools.PersistCommand(
                "wf-secured", "标题", "描述", "P1", "", "", "trace-sec", "u-1"));

        assertThat(receivedTokens).containsExactly("graph-secret");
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
    @DisplayName("落库创建需求、写审批意见并交回评审队列，返回需求编号")
    void persistCreatesRequirementAndSubmitsReview() {
        responses.put("POST /api/v1/requirements",
                "{\"code\":0,\"message\":\"ok\",\"data\":" + record(300, "REQ-20261227-0100", "DRAFT", 1) + "}");
        responses.put("POST /api/v1/requirements/300/comments", "{\"code\":0,\"message\":\"ok\",\"data\":null}");
        responses.put("POST /api/v1/requirements/300/transitions",
                "{\"code\":0,\"message\":\"ok\",\"data\":" + record(300, "REQ-20261227-0100", "REVIEWING", 2) + "}");

        RequirementWorkflowTools.PersistedRequirement persisted = tools.persistRequirement(
                new RequirementWorkflowTools.PersistCommand("wf-new-1", "标题", "描述", "P1", "分析结论",
                        "审批意见", "trace-1", "u-1"));

        assertThat(persisted.requirementId()).isEqualTo("REQ-20261227-0100");
        assertThat(requests).hasSize(3);
        assertThat(requests.get(1)).contains("POST /api/v1/requirements/300/comments").contains("审批意见");
        assertThat(requests.get(2))
                .contains("POST /api/v1/requirements/300/transitions")
                .contains("\"action\":\"submit_review\"")
                .contains("\"version\":1");
    }

    @Test
    @DisplayName("创建请求显式携带 reviewer，避免平台防自审兜底挡住后续审批")
    void persistSendsExplicitReviewer() {
        responses.put("POST /api/v1/requirements",
                "{\"code\":0,\"message\":\"ok\",\"data\":" + record(303, "REQ-20261227-0103", "DRAFT", 1) + "}");
        responses.put("POST /api/v1/requirements/303/comments", "{\"code\":0,\"message\":\"ok\",\"data\":null}");
        responses.put("POST /api/v1/requirements/303/transitions",
                "{\"code\":0,\"message\":\"ok\",\"data\":" + record(303, "REQ-20261227-0103", "REVIEWING", 2) + "}");

        tools.persistRequirement(new RequirementWorkflowTools.PersistCommand(
                "wf-new-3", "标题", "描述", "P1", "分析结论", "审批意见", "trace-3", "reporter-1", "reviewer-1"));

        assertThat(requests.get(0)).contains("\"reviewer\":\"reviewer-1\"");
    }

    @Test
    @DisplayName("未指定 reviewer 时创建请求不带该字段，交由平台按既有规则处理")
    void persistOmitsBlankReviewer() {
        responses.put("POST /api/v1/requirements",
                "{\"code\":0,\"message\":\"ok\",\"data\":" + record(304, "REQ-20261227-0104", "DRAFT", 1) + "}");
        responses.put("POST /api/v1/requirements/304/comments", "{\"code\":0,\"message\":\"ok\",\"data\":null}");
        responses.put("POST /api/v1/requirements/304/transitions",
                "{\"code\":0,\"message\":\"ok\",\"data\":" + record(304, "REQ-20261227-0104", "REVIEWING", 2) + "}");

        tools.persistRequirement(new RequirementWorkflowTools.PersistCommand(
                "wf-new-4", "标题", "描述", "P1", "分析结论", "审批意见", "trace-4", "reporter-1", ""));

        assertThat(requests.get(0)).doesNotContain("reviewer");
    }

    @Test
    @DisplayName("after-persist=none 时只创建不流转，保留 DRAFT")
    void persistWithoutSubmitReviewKeepsDraft() {
        responses.put("POST /api/v1/requirements",
                "{\"code\":0,\"message\":\"ok\",\"data\":" + record(301, "REQ-20261227-0101", "DRAFT", 1) + "}");
        RdmpRequirementWorkflowTools plain = new RdmpRequirementWorkflowTools(
                "http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofSeconds(5), "u-1", "none");

        plain.persistRequirement(new RequirementWorkflowTools.PersistCommand(
                "wf-new-2", "标题", "描述", "P1", "", "", "trace-2", "u-1"));

        assertThat(requests).hasSize(1);
        assertThat(requests.get(0)).startsWith("POST /api/v1/requirements?");
    }

    @Test
    @DisplayName("交回评审失败时如实报「已创建但未进评审」，不让上层误以为整条链路成功")
    void persistSubmitReviewFailureIsSurfaced() {
        responses.put("POST /api/v1/requirements",
                "{\"code\":0,\"message\":\"ok\",\"data\":" + record(302, "REQ-20261227-0102", "DRAFT", 1) + "}");
        responses.put("POST /api/v1/requirements/302/transitions",
                "{\"code\":1002,\"message\":\"非法流转动作: submit_review（当前 DRAFT）\"}");

        assertThatThrownBy(() -> tools.persistRequirement(new RequirementWorkflowTools.PersistCommand(
                "wf-new-3", "标题", "描述", "P1", "", "", "trace-3", "u-1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("REQ-20261227-0102")
                .hasMessageContaining("未能进入评审");
    }
}
