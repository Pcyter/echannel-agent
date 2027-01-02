package com.nxch.agent.runtime.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Runtime 启动自检：缺少 RDMP 内部服务凭证时给出可定位的告警，不阻止服务启动。
 * 日志不输出凭证值。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RdmpAuthStartupCheck implements ApplicationRunner {

    static final String CONFIG_KEY = "RDMP_INTERNAL_TOKEN / agent.rdmp.internal-token";

    private final RdmpProperties properties;

    @Override
    public void run(ApplicationArguments args) {
        if (properties.getInternalToken().isBlank()) {
            log.warn("RDMP 内部服务凭证未配置（{} 为空）：对话中的需求查询与写入可能因未认证而被需求平台拒绝（1013）。"
                    + "请与 RDMP 使用相同的内部凭证配置。", CONFIG_KEY);
        } else {
            log.info("RDMP 内部服务凭证已配置（{}）。", CONFIG_KEY);
        }
    }
}
