package com.nxch.agent.app.rdmp;

import com.nxch.agent.app.config.RdmpProperties;
import com.nxch.agent.app.rdmp.RdmpDtos.CreateProjectRequest;
import com.nxch.agent.app.rdmp.RdmpDtos.ProjectDetail;
import com.nxch.agent.app.rdmp.RdmpDtos.ProjectView;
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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RdmpClientTest {

    private HttpServer server;
    private RdmpClient client;
    private final List<String> receivedPaths = new ArrayList<>();
    private final List<String> receivedUsers = new ArrayList<>();
    private volatile String responseBody = "";
    private volatile int responseStatus = 200;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/projects", exchange -> {
            receivedPaths.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            receivedUsers.add(exchange.getRequestHeaders().getFirst("X-User-Id"));
            byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(responseStatus, out.length);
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

    @Test
    void createProjectCallsU01AndReturnsView() {
        responseBody = "{\"code\":0,\"message\":\"ok\",\"data\":{\"id\":7,\"projectCode\":\"DEMO_P1\","
                + "\"name\":\"演示项目\",\"description\":\"d\",\"owner\":\"alice\",\"status\":1,"
                + "\"createdAt\":null,\"updatedAt\":null},\"traceId\":\"tr1\"}";
        ProjectView view = client.createProject(new CreateProjectRequest("DEMO_P1", "演示项目", "d", "alice"), "alice");

        assertThat(view.id()).isEqualTo(7L);
        assertThat(view.projectCode()).isEqualTo("DEMO_P1");
        assertThat(view.status()).isEqualTo(1);
        assertThat(receivedPaths).containsExactly("POST /api/v1/projects");
        assertThat(receivedUsers).containsExactly("alice");
    }

    @Test
    void listProjectsCallsU02() {
        responseBody = "{\"code\":0,\"message\":\"ok\",\"data\":[{\"id\":7,\"projectCode\":\"DEMO_P1\","
                + "\"name\":\"演示项目\",\"description\":null,\"owner\":\"alice\",\"status\":1,"
                + "\"createdAt\":null,\"updatedAt\":null}],\"traceId\":\"tr1\"}";
        List<ProjectView> views = client.listProjects();

        assertThat(views).hasSize(1);
        assertThat(views.get(0).name()).isEqualTo("演示项目");
        assertThat(receivedPaths).containsExactly("GET /api/v1/projects");
    }

    @Test
    void projectDetailCallsU03() {
        responseBody = "{\"code\":0,\"message\":\"ok\",\"data\":{\"id\":7,\"projectCode\":\"DEMO_P1\","
                + "\"name\":\"演示项目\",\"description\":null,\"owner\":\"alice\",\"status\":1,"
                + "\"createdAt\":null,\"updatedAt\":null,\"statusCounts\":{\"DRAFT\":2,\"REVIEWING\":1}},"
                + "\"traceId\":\"tr1\"}";
        ProjectDetail detail = client.projectDetail(7L);

        assertThat(detail.statusCounts()).containsEntry("DRAFT", 2L);
        assertThat(receivedPaths).containsExactly("GET /api/v1/projects/7");
    }

    @Test
    void archiveProjectCallsU04AndReturnsFrozenView() {
        responseBody = "{\"code\":0,\"message\":\"ok\",\"data\":{\"id\":7,\"projectCode\":\"DEMO_P1\","
                + "\"name\":\"演示项目\",\"description\":null,\"owner\":\"alice\",\"status\":0,"
                + "\"createdAt\":null,\"updatedAt\":null},\"traceId\":\"tr1\"}";
        ProjectView view = client.archiveProject(7L, "alice");

        assertThat(view.status()).isEqualTo(0);
        assertThat(receivedPaths).containsExactly("POST /api/v1/projects/7/archive");
        assertThat(receivedUsers).containsExactly("alice");
    }

    @Test
    void upstreamErrorCodeSurfacesInToolException() {
        responseBody = "{\"code\":1004,\"message\":\"项目编码重复\",\"data\":null,\"traceId\":\"tr1\"}";
        assertThatThrownBy(() -> client.createProject(new CreateProjectRequest("DEMO_P1", "x", null, null), "alice"))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1004");

        receivedPaths.clear();
        responseBody = "{\"code\":1001,\"message\":\"项目不存在\",\"data\":null,\"traceId\":\"tr1\"}";
        assertThatThrownBy(() -> client.projectDetail(99L))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1001");
    }

    @Test
    void httpErrorBodyIsConvertedToUnifiedErrorCode() {
        // RDMP 业务错误以 HTTP 400 返回，错误体仍是 {code,message,traceId}
        responseStatus = 400;
        responseBody = "{\"code\":1004,\"message\":\"项目编码重复\",\"data\":null,\"traceId\":\"tr9\"}";

        assertThatThrownBy(() -> client.createProject(new CreateProjectRequest("DEMO_P1", "x", null, null), "alice"))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1004")
                .hasMessageContaining("项目编码重复")
                .hasMessageContaining("tr9");
    }
}
