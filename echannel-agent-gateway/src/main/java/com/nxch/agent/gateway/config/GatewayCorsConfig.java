package com.nxch.agent.gateway.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * V1.3：网关 CORS 配置（单一来源）。
 *
 * <p>backend 模式下前端（:5173）直连网关（:8080），浏览器强制同源策略，网关必须返回
 * Access-Control-Allow-Origin。用 WebMvcConfigurer 而非再叠一个 CorsFilter Bean——
 * Gateway 自身已注册 CORS 处理，重复 Filter 会导致响应头出现两份 allow-origin，
 * 浏览器会因重复头直接判 CORS 失败（实测踩坑）。生产内网同源部署时无需 CORS。</p>
 */
@Configuration
public class GatewayCorsConfig implements WebMvcConfigurer {

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders("X-Trace-Id")
                .allowCredentials(true);
    }
}
