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
        mvc.perform(get("/boom/1005")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1005));
        mvc.perform(get("/boom/1006")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1006));
        mvc.perform(get("/boom/1008")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1008));
    }

    /**
     * 项目管理能力已下线：四个项目路径不得再有控制器映射。
     * 未映射路径在真机上由 NoResourceFoundException 处理器转 404 + code=1001（下一条断言 + smoke 覆盖）。
     * 注意：本用例扫描构建产物，删除控制器后需 clean 构建，否则 target 里的旧 class 会被扫到。
     */
    @Test
    void 四个项目路径不再有控制器映射() throws Exception {
        var provider = new org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider(false);
        provider.addIncludeFilter(new org.springframework.core.type.filter.AnnotationTypeFilter(
                org.springframework.web.bind.annotation.RestController.class));
        java.util.Set<String> paths = new java.util.TreeSet<>();
        for (org.springframework.beans.factory.config.BeanDefinition bd
                : provider.findCandidateComponents("com.nxch.agent.rdmp.web")) {
            Class<?> clazz = Class.forName(bd.getBeanClassName());
            var typeMapping = org.springframework.core.annotation.AnnotatedElementUtils
                    .findMergedAnnotation(clazz, org.springframework.web.bind.annotation.RequestMapping.class);
            String prefix = (typeMapping != null && typeMapping.value().length > 0) ? typeMapping.value()[0] : "";
            for (java.lang.reflect.Method m : clazz.getDeclaredMethods()) {
                var rm = org.springframework.core.annotation.AnnotatedElementUtils
                        .findMergedAnnotation(m, org.springframework.web.bind.annotation.RequestMapping.class);
                if (rm == null) {
                    continue;
                }
                for (String p : rm.value()) {
                    paths.add(prefix + p);
                }
            }
        }
        assertThat(paths).as("web 包应扫描到需求/统计/字典等控制器映射").isNotEmpty();
        assertThat(paths).as("项目接口已下线，不应存在任何项目路径")
                .noneMatch(p -> p.equals("/api/v1/projects") || p.startsWith("/api/v1/projects/"));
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

    /** 四个项目路径（含 POST）走同一条未映射路径分支：404 + code=1001。 */
    @Test
    void 四个项目路径返回404与code1001() {
        var handler = new GlobalExceptionHandler();
        Object[][] cases = {
                {org.springframework.http.HttpMethod.POST, "/api/v1/projects"},
                {org.springframework.http.HttpMethod.GET, "/api/v1/projects"},
                {org.springframework.http.HttpMethod.GET, "/api/v1/projects/1"},
                {org.springframework.http.HttpMethod.POST, "/api/v1/projects/1/archive"}
        };
        for (Object[] c : cases) {
            var resp = handler.handleNotFound(new org.springframework.web.servlet.resource.NoResourceFoundException(
                    (org.springframework.http.HttpMethod) c[0], (String) c[1], null));
            assertThat(resp.getStatusCode().value()).as("%s %s", c[0], c[1]).isEqualTo(404);
            assertThat(resp.getBody().code()).as("%s %s", c[0], c[1]).isEqualTo(1001);
        }
    }

}
