package com.nxch.agent.common.startup;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;

/**
 * 启动报告监听器：应用就绪后为所在进程输出方框与一条固定字段的启动结果。
 *
 * <p>由 {@link StartupReportAutoConfiguration} 以 {@code @Bean} 注册，本类刻意不加 {@code @Component}：
 * app 的组件扫描覆盖 {@code com.nxch.agent}，若同时被扫描和自动配置注册，会出现同名 bean 冲突。</p>
 *
 * <p>端口取运行中 WebServer 的实际绑定值，{@code --server.port} 覆盖或端口漂移时同样准确；
 * 本类只做取值，样式与回退规则在 {@link StartupReport}。</p>
 */
@Slf4j
public class StartupReportPrinter implements ApplicationListener<ApplicationReadyEvent> {

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        Environment environment = event.getApplicationContext().getEnvironment();
        log.info(StartupReport.render(
                environment.getProperty("spring.application.name"),
                event.getSpringApplication().getMainApplicationClass(),
                resolvePort(event),
                environment.getActiveProfiles(),
                event.getTimeTaken() == null ? 0L : event.getTimeTaken().toMillis()));
    }

    private static int resolvePort(ApplicationReadyEvent event) {
        if (event.getApplicationContext() instanceof WebServerApplicationContext web) {
            return web.getWebServer().getPort();
        }
        return -1;
    }
}
