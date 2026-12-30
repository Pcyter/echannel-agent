package com.nxch.agent.rdmp.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

/**
 * CORS 兜底（决策记录 11 号 Q2）：接口优先走前端网关转发；本配置保证前端直连时也可用。
 * 内网无鉴权口径已声明，全放行仅作兜底。
 *
 * <p>单体形态下由 gateway 模块的统一 CORS 配置负责，避免与 CorsFilter 叠加出两份响应头。</p>
 */
@Configuration
@ConditionalOnProperty(name = "agent.rdmp.standalone", havingValue = "true", matchIfMissing = true)
public class CorsConfig {

    @Bean
    public CorsFilter rdmpCorsFilter() {
        CorsConfiguration config = new CorsConfiguration();
        config.addAllowedOriginPattern("*");
        config.addAllowedHeader("*");
        config.addAllowedMethod("*");
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return new CorsFilter(source);
    }
}
