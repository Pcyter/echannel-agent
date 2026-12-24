package com.nxch.agent.app.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 启动完成信息：项目图标、项目名称、实际绑定端口。
 * 端口取自运行中的 WebServer，而非配置值，--server.port 覆盖或冲突漂移时同样准确。
 */
@Component
public class StartupInfoPrinter {

    private static final Logger log = LoggerFactory.getLogger(StartupInfoPrinter.class);

    private static final String BANNER = """


                    /\\        
     ___     ______/  \\______     ___
        \\  /                 \\  /
         \\/                   \\/


            """;

    @EventListener(ApplicationReadyEvent.class)
    public void onReady(ApplicationReadyEvent event) {
        int port = -1;
        if (event.getApplicationContext() instanceof WebServerApplicationContext web) {
            port = web.getWebServer().getPort();
        }
        log.info("{}echannel-agent 已启动，端口: {}",
                BANNER,
                port > 0 ? String.valueOf(port) : "未知（非 Web 环境）");
    }
}
