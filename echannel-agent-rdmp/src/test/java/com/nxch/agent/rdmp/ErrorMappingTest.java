package com.nxch.agent.rdmp;

import com.nxch.agent.rdmp.service.BizException;
import com.nxch.agent.rdmp.controller.RdmpGlobalExceptionHandler;
import com.nxch.agent.common.trace.TraceContext;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.resource.NoResourceFoundException;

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
        mvc = MockMvcBuilders.standaloneSetup(new ThrowingController())
                .setControllerAdvice(new RdmpGlobalExceptionHandler())
                .build();
    }

    /** 仅抛业务异常的探针控制器。 */
    @RestController
    static class ThrowingController {
        @GetMapping("/boom/{code}")
        public String boom(@PathVariable int code) {
            throw new BizException(code, "业务错误");
        }
    }

    @Test
    void 业务码1001映射404且体保code() throws Exception {
        mvc.perform(get("/boom/1001"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(1001));
    }

    @Test
    void 其余业务码映射400() throws Exception {
        mvc.perform(get("/boom/1005")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1005));
        mvc.perform(get("/boom/1006")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1006));
        mvc.perform(get("/boom/1008")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1008));
    }

    @Test
    void 静态资源不存在异常映射404_1001() {
        // standalone MockMvc 抛旧类型 NoHandlerFoundException（真机为 NoResourceFoundException，
        // 已由 e2e 验证 404+1001），此处直接断言 handler 方法语义
        var resp = new RdmpGlobalExceptionHandler()
                .handleNotFound(new NoResourceFoundException(
                        HttpMethod.GET, "/no/such/path", null));
        assertThat(resp.getStatusCode().value()).isEqualTo(404);
        assertThat(resp.getBody().code()).isEqualTo(1001);
    }

    @Test
    void 业务异常被拒时留下含码值与路径的WARN() throws Exception {
        // 例外说明（add-gateway-observability）：测试需要 ch.qos.logback.classic.Logger 具体类型才能挂
        // ListAppender，@Slf4j 生成的 SLF4J 门面引用无法 addAppender，故此处保留 LoggerFactory。
        ch.qos.logback.classic.Logger handlerLogger =
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(RdmpGlobalExceptionHandler.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        handlerLogger.addAppender(appender);
        try {
            TraceContext.set("t-err", null, "rxw");
            mvc.perform(get("/boom/1008"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(1008));

            var line = appender.list.stream()
                    .filter(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                    .filter(m -> m.startsWith("request.rejected"))
                    .findFirst();
            assertThat(line).isPresent();
            assertThat(line.get()).contains("code=1008").contains("path=/boom/1008").contains("operator=rxw");
        } finally {
            handlerLogger.detachAppender(appender);
            appender.stop();
            TraceContext.clear();
        }
    }

    @Test
    void 参数类型不匹配返回400统一信封且稳定() throws Exception {
        // B-06：非数字路径参数不得落到 500/HTML 双态
        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/boom/not-a-number"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(1006))
                    .andExpect(jsonPath("$.message").value(Matchers.containsString("参数格式不正确")));
        }
    }

    @Test
    void 未预期异常返回固定中文且不含类名() {
        // 对应 rdmp-requirement-management「未预期异常的响应文案固定」与 P4-3
        var resp = new RdmpGlobalExceptionHandler()
                .handleUnexpected(new IllegalStateException("db down"),
                        new MockHttpServletRequest());

        assertThat(resp.getStatusCode().value()).isEqualTo(500);
        assertThat(resp.getBody().code()).isEqualTo(500);
        assertThat(resp.getBody().message())
                .isEqualTo("服务暂时不可用，请稍后重试。")
                .doesNotContain("IllegalStateException")
                .doesNotContain("db down");
    }

}
