package com.nxch.agent.rdmp.auth;

import com.nxch.agent.rdmp.config.AuthProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 启动自检：内部服务凭证为空时明确告警，避免静默关闭内部通道后只在对话中表现为“查不到需求”。
 * 日志只记录配置是否就绪，绝不输出凭证值。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InternalAuthStartupCheck implements ApplicationRunner {

    static final String CONFIG_KEY = "RDMP_INTERNAL_TOKEN / rdmp.auth.internal-token";

    private final AuthProperties properties;

    @Override
    public void run(ApplicationArguments args) {
        if (properties.getInternalToken().isBlank()) {
            log.warn("RDMP 内部服务凭证未配置（{} 为空）：内部服务通道已关闭，"
                    + "Agent/Graph 调用需求接口将返回 1013 请先登录。"
                    + "请为 RDMP、Runtime、Graph 配置一致的内部凭证。", CONFIG_KEY);
        } else {
            log.info("RDMP 内部服务凭证已配置（{}），内部服务通道已启用。", CONFIG_KEY);
        }
    }
}
