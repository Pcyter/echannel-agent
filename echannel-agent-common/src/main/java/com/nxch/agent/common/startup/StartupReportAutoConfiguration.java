package com.nxch.agent.common.startup;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/**
 * 启动报告的自动配置：五个服务只要有 {@code common} 在 classpath 上，就自动获得同一份启动报告。
 *
 * <p>开关为 {@code agent.startup.report.enabled}（缺省开启），需要纯 Boot 原始输出时按服务关闭；
 * 属性直接用 {@code @ConditionalOnProperty} 判定而不新增 {@code @ConfigurationProperties}，
 * 因为各服务的属性扫描范围只覆盖自己的包，扫不到 common。</p>
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = "agent.startup.report", name = "enabled", matchIfMissing = true)
public class StartupReportAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public StartupReportPrinter startupReportPrinter() {
        return new StartupReportPrinter();
    }
}
