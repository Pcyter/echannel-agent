package com.nxch.agent.runtime.rdmp;

import com.nxch.agent.runtime.config.RdmpProperties;
import com.nxch.agent.runtime.dto.RdmpDtos.CreateRequirementRequest;
import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementDetail;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementView;
import com.nxch.agent.core.tool.ToolException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RdmpClientTest {

    private HttpServer server;
    private RdmpClient client;
    private final List<String> receivedPaths = new ArrayList<>();
    private final List<String> receivedQueries = new ArrayList<>();
    private final List<String> receivedUsers = new ArrayList<>();
    private final List<String> receivedTokens = new ArrayList<>();
    private volatile String responseBody = "";
    private volatile int responseStatus = 200;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/requirements", exchange -> {
            receivedPaths.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            receivedQueries.add(String.valueOf(exchange.getRequestURI().getQuery()));
            receivedUsers.add(exchange.getRequestHeaders().getFirst("X-User-Id"));
            receivedTokens.add(exchange.getRequestHeaders().getFirst("X-Internal-Token"));
            byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(responseStatus, out.length == 0 ? -1 : out.length);
            try (var os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
        RdmpProperties props = new RdmpProperties();
        props.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        client = new RdmpClient(props);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static final String VIEW_JSON = "{\"id\":7,\"reqCode\":\"REQ-20261223-0001\",\"title\":\"登录失败重试\","
            + "\"description\":null,\"type\":\"FEATURE\",\"priority\":\"P2\",\"status\":\"DRAFT\","
            + "\"owner\":null,\"reporter\":\"alice\",\"reviewer\":null,\"expectDate\":null,\"acceptDate\":null,"
            + "\"version\":1,\"createdBy\":\"alice\",\"updatedBy\":\"alice\","
            + "\"createdAt\":\"2026-12-23T10:00:00\",\"updatedAt\":\"2026-12-23T10:00:00\"}";

    @Test
    void createCallsU05AndReturnsView() {
        responseBody = "{\"code\":0,\"message\":\"ok\",\"data\":" + VIEW_JSON + ",\"traceId\":\"tr1\"}";
        RequirementView view = client.create(
                new CreateRequirementRequest("登录失败重试", null, null, null, null, null, null), "alice");

        assertThat(view.id()).isEqualTo(7L);
        assertThat(view.reqCode()).isEqualTo("REQ-20261223-0001");
        assertThat(view.status()).isEqualTo("DRAFT");
        assertThat(receivedPaths).containsExactly("POST /api/v1/requirements");
        assertThat(receivedUsers).containsExactly("alice");
    }

    @Test
    void pageCallsU06WithFilters() {
        responseBody = "{\"code\":0,\"message\":\"ok\",\"data\":{\"total\":1,\"page\":1,\"size\":20,"
                + "\"records\":[" + VIEW_JSON + "]},\"traceId\":\"tr1\"}";
        PageResult<RequirementView> page = client.page("DRAFT", null, null, null, 1, 20);

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.records()).hasSize(1);
        assertThat(receivedPaths).containsExactly("GET /api/v1/requirements");
        assertThat(receivedQueries.get(0)).contains("status=DRAFT");
    }

    @Test
    void pageWithReqCodePassesExactFilter() {
        responseBody = "{\"code\":0,\"message\":\"ok\",\"data\":{\"total\":1,\"page\":1,\"size\":20,"
                + "\"records\":[" + VIEW_JSON + "]},\"traceId\":\"tr1\"}";
        PageResult<RequirementView> page = client.page(null, null, null, null, "REQ-20261223-0001", 1, 20);

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.records().get(0).reqCode()).isEqualTo("REQ-20261223-0001");
        assertThat(receivedPaths).containsExactly("GET /api/v1/requirements");
        assertThat(receivedQueries.get(0)).contains("reqCode=REQ-20261223-0001");
        assertThat(receivedQueries.get(0)).doesNotContain("keyword=");
    }

    @Test
    void pageWithoutReqCodeKeepsBehaviorUnchanged() {
        responseBody = "{\"code\":0,\"message\":\"ok\",\"data\":{\"total\":0,\"page\":1,\"size\":20,"
                + "\"records\":[]},\"traceId\":\"tr1\"}";
        PageResult<RequirementView> page = client.page("DRAFT", null, null, null, 1, 20);

        assertThat(page.total()).isZero();
        assertThat(receivedQueries.get(0)).doesNotContain("reqCode=");
    }

    @Test
    void pageWithReqCodeSurfacesUpstreamError() {
        responseStatus = 404;
        responseBody = "{\"code\":1001,\"message\":\"需求不存在\",\"data\":null,\"traceId\":\"tr-404\"}";

        assertThatThrownBy(() -> client.page(null, null, null, null, "REQ-20990101-0001", 1, 20))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1001");
    }

    @Test
    void detailCallsU07() {
        responseBody = "{\"code\":0,\"message\":\"ok\",\"data\":{\"requirement\":" + VIEW_JSON + ","
                + "\"type\":{\"code\":\"FEATURE\",\"label\":\"功能\",\"color\":\"primary\"},"
                + "\"priority\":{\"code\":\"P2\",\"label\":\"P2 中\",\"color\":\"primary\"},"
                + "\"status\":{\"code\":\"DRAFT\",\"label\":\"草稿\",\"color\":\"info\"}},\"traceId\":\"tr1\"}";
        RequirementDetail detail = client.detail(7L);

        assertThat(detail.requirement().reqCode()).isEqualTo("REQ-20261223-0001");
        assertThat(detail.status().label()).isEqualTo("草稿");
        assertThat(receivedPaths).containsExactly("GET /api/v1/requirements/7");
    }

    @Test
    void upstreamErrorCodeSurfacesInToolException() {
        responseBody = "{\"code\":1006,\"message\":\"标题不能为空\",\"data\":null,\"traceId\":\"tr1\"}";
        assertThatThrownBy(() -> client.create(
                new CreateRequirementRequest("", null, null, null, null, null, null), "alice"))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1006");

        receivedPaths.clear();
        responseBody = "{\"code\":1001,\"message\":\"需求不存在\",\"data\":null,\"traceId\":\"tr1\"}";
        assertThatThrownBy(() -> client.detail(99L))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1001");
    }

    @Test
    void upstreamUnreachableSurfacesAsPlatformUnavailable() {
        // D-07：连接不可达不得被当成「需求不存在」——文案带「需求平台」，供 UserFacingText 分类命中
        server.stop(0);
        assertThatThrownBy(() -> client.detail(7L))
                .isInstanceOf(RdmpUnavailableException.class)
                .hasMessageContaining("需求平台暂时不可用");
    }

    @Test
    void internalTokenIsSentWhenConfigured() {
        responseBody = "{\"code\":0,\"message\":\"ok\",\"data\":" + VIEW_JSON + ",\"traceId\":\"tr1\"}";
        client.create(new CreateRequirementRequest("登录失败重试", null, null, null, null, null, null), "alice");
        assertThat(receivedTokens).containsExactly((String) null);

        receivedTokens.clear();
        RdmpProperties securedProps = new RdmpProperties();
        securedProps.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        securedProps.setInternalToken("runtime-secret");
        responseBody = "{\"code\":0,\"message\":\"ok\",\"data\":{\"requirement\":" + VIEW_JSON + ","
                + "\"type\":{\"code\":\"FEATURE\",\"label\":\"功能\",\"color\":\"primary\"},"
                + "\"priority\":{\"code\":\"P2\",\"label\":\"P2 中\",\"color\":\"primary\"},"
                + "\"status\":{\"code\":\"DRAFT\",\"label\":\"草稿\",\"color\":\"info\"}},\"traceId\":\"tr1\"}";
        new RdmpClient(securedProps).detail(7L);
        assertThat(receivedTokens).containsExactly("runtime-secret");
    }

    @Test
    void unauthorizedErrorBodyIsConvertedToUnifiedErrorCode() {
        responseStatus = 401;
        responseBody = "{\"code\":1013,\"message\":\"请先登录\",\"data\":null,\"traceId\":\"tr-401\"}";
        assertThatThrownBy(() -> client.detail(7L))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1013")
                .hasMessageContaining("请先登录");
    }

    @Test
    void authAndPermissionErrorCodesPreserveBusinessCodeAndTraceId() {
        int[] statuses = {401, 403, 403};
        int[] codes = {1013, 1015, 1016};
        for (int i = 0; i < codes.length; i++) {
            responseStatus = statuses[i];
            responseBody = "{\"code\":" + codes[i] + ",\"message\":\"请按提示处理\",\"data\":null,\"traceId\":\"tr-auth-" + codes[i] + "\"}";
            assertThatThrownBy(() -> client.detail(7L))
                    .isInstanceOf(ToolException.class)
                    .isNotInstanceOf(RdmpUnavailableException.class)
                    .hasMessageContaining("RDMP code=" + codes[i])
                    .hasMessageContaining("请按提示处理")
                    .hasMessageContaining("tr-auth-" + codes[i]);
        }
    }

    @Test
    void nonJson401IsNormalizedTo1013WithoutLeakingRawBody() {
        responseStatus = 401;
        responseBody = "<html><body>Unauthorized proxy page secret-body</body></html>";

        assertThatThrownBy(() -> client.detail(7L))
                .isInstanceOf(ToolException.class)
                .isNotInstanceOf(RdmpUnavailableException.class)
                .hasMessageContaining("RDMP code=1013")
                .hasMessageContaining("请先登录")
                .hasMessageContaining("traceId=")
                .hasMessageNotContaining("Unauthorized proxy page")
                .hasMessageNotContaining("secret-body");
    }

    @Test
    void httpErrorBodyIsConvertedToUnifiedErrorCode() {
        // RDMP 业务错误以 HTTP 400 返回，错误体仍是 {code,message,traceId}
        responseStatus = 400;
        responseBody = "{\"code\":1005,\"message\":\"需求已被他人修改\",\"data\":null,\"traceId\":\"tr9\"}";

        assertThatThrownBy(() -> client.detail(7L))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1005")
                .hasMessageContaining("需求已被他人修改")
                .hasMessageContaining("tr9");
    }
}
