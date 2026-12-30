package com.nxch.agent.graph.workflow;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 启动即打印需求工具的实际生效模式。
 *
 * <p>两种模式的对外能力差别很大：{@code local} 只把新建需求落在进程内存、且拒绝既有需求评审；
 * {@code rdmp} 才真正读写需求平台。过去这条配置沉默地取默认值，验收时很容易把演示链路当成
 * 真实链路，所以启动就用 WARN 把模式与数据面指向说清楚。</p>
 */
@Component
@Slf4j
public class WorkflowToolsModeReporter {

    private final String mode;
    private final String rdmpUrl;

    public WorkflowToolsModeReporter(
            @Value("${agent.workflow-tools.mode:rdmp}") String mode,
            @Value("${agent.workflow-tools.rdmp-url:}") String rdmpUrl) {
        this.mode = mode == null || mode.isBlank() ? "rdmp" : mode.trim();
        this.rdmpUrl = rdmpUrl == null ? "" : rdmpUrl.trim();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void report() {
        if ("inprocess".equalsIgnoreCase(mode)) {
            log.info("需求工具模式=inprocess：模块化单体进程内直连需求平台服务层，数据面不经过 HTTP 端口");
            return;
        }
        if ("rdmp".equalsIgnoreCase(mode)) {
            log.info("需求工具模式=rdmp：预检与流转走需求平台真实接口，数据面 {}", rdmpUrl);
            return;
        }
        log.warn("需求工具模式={}：进程内桩实现，新建需求只落内存、既有需求评审会被直接拒绝；"
                + "需要真实写库请设置 agent.workflow-tools.mode=rdmp（或 inprocess）后重试", mode);
    }
}
