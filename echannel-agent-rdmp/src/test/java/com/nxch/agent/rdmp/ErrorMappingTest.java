package com.nxch.agent.rdmp;

import com.nxch.agent.rdmp.service.BizException;
import com.nxch.agent.rdmp.web.GlobalExceptionHandler;
import com.nxch.agent.rdmp.web.PingController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 控制器与异常映射测试（standalone，Boot 4 无 @AutoConfigureMockMvc，ADR-20261213-13）。
 */
class ErrorMappingTest {

    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new PingController(), new ThrowingController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    /** 仅抛业务异常的探针控制器。 */
    @org.springframework.web.bind.annotation.RestController
    static class ThrowingController {
        @org.springframework.web.bind.annotation.GetMapping("/boom/{code}")
        public String boom(@org.springframework.web.bind.annotation.PathVariable int code) {
            throw new BizException(code, "业务错误");
        }
    }

    @Test
    void ping返回统一响应体() throws Exception {
        mvc.perform(get("/api/v1/ping"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value("pong"))
                .andExpect(jsonPath("$.traceId").exists());
    }

    @Test
    void 业务码1001映射404且体保code() throws Exception {
        mvc.perform(get("/boom/1001"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(1001));
    }

    @Test
    void 其余业务码映射400() throws Exception {
        mvc.perform(get("/boom/1004")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1004));
        mvc.perform(get("/boom/1006")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1006));
        mvc.perform(get("/boom/1008")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1008));
    }

    @Test
    void 静态资源不存在异常映射404_1001() {
        // standalone MockMvc 抛旧类型 NoHandlerFoundException（真机为 NoResourceFoundException，
        // 已由 e2e 验证 404+1001），此处直接断言 handler 方法语义
        var resp = new GlobalExceptionHandler()
                .handleNotFound(new org.springframework.web.servlet.resource.NoResourceFoundException(
                        org.springframework.http.HttpMethod.GET, "/no/such/path", null));
        assertThat(resp.getStatusCode().value()).isEqualTo(404);
        assertThat(resp.getBody().code()).isEqualTo(1001);
    }

}
