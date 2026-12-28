package com.nxch.agent.core.tool.impl;

import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolNotAllowedException;
import com.nxch.agent.core.tool.ToolResult;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 配置快照工具（只读）。当前返回演示数据，用于验证工具契约与越权校验。
 * 接入 Nacos 时只允许读取白名单 dataId，且返回值必须先脱敏。
 */
@Component
public class ReadConfigSnapshotTool implements AgentTool<ReadConfigSnapshotTool.Input, ToolResult> {

    private final boolean allowDemoData;

    public ReadConfigSnapshotTool(
            @Value("${agent.tools.config-snapshot.allow-demo:true}") boolean allowDemoData) {
        this.allowDemoData = allowDemoData;
    }

    public record Input(String dataId, String group) {
    }

    @Override
    public String name() {
        return "read_config_snapshot";
    }

    @Override
    public String description() {
        return "读取指定 dataId 的配置快照（只读，值已脱敏）。仅限白名单 dataId；"
                + "不要用于修改配置，也不要在未授权环境调用。";
    }

    @Override
    public Class<Input> inputType() {
        return Input.class;
    }

    @Override
    public Permission permission() {
        return Permission.READ_ONLY;
    }

    @Override
    public ToolResult invoke(Input input, ToolContext ctx) {
        if (input == null || input.dataId() == null || input.dataId().isBlank()) {
            throw new ToolNotAllowedException(name(), "dataId 不能为空");
        }
        if (!allowDemoData) {
            throw new ToolNotAllowedException(name(), "配置快照工具未启用");
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("dataId", input.dataId());
        data.put("group", input.group() == null ? "DEFAULT_GROUP" : input.group());
        data.put("env", ctx.env());
        data.put("source", "demo");
        data.put("content", "db.url=jdbc:ob://***\nredis.cluster=10.12.33.*\nfeature.agent.enabled=true");
        data.put("note", "演示数据，未连接 Nacos");

        return ToolResult.ok(data, "已返回脱敏后的配置快照（演示数据）");
    }
}
