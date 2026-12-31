package com.nxch.agent.runtime.dialogue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.runtime.config.AgentProperties;
import io.agentscope.harness.agent.tools.ToolsConfig;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 工作区只读种子：从 classpath 物化 {@code AGENTS.md}、{@code knowledge/}、
 * {@code subagents/} 与 {@code tools.json} 到 {@code agent.harness.workspace}。
 *
 * <p>种子文件受配置审计管控：已存在的 {@code AGENTS.md} / 子 Agent 声明不被覆盖，
 * {@code tools.json} 每次启动按 classpath 原文刷新，避免运行时被改写放开高危工具。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class HarnessWorkspaceSeed {

    private static final List<String> SEEDS = List.of(
            "AGENTS.md", "tools.json", "knowledge/README.md", "subagents/requirement-reviewer.md");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AgentProperties properties;

    @PostConstruct
    public void initialize() {
        materialize(Path.of(properties.harness().workspace()));
    }

    /**
     * 把 classpath 种子物化到指定根目录。会话子目录复用同一逻辑：
     * 已存在的非 {@code tools.json} 文件不覆盖，{@code tools.json} 每次按原文刷新。
     */
    public void materialize(Path root) {
        for (String seed : SEEDS) {
            try {
                Path target = root.resolve(seed);
                if (Files.exists(target) && !"tools.json".equals(seed)) {
                    continue;
                }
                Files.createDirectories(target.getParent() == null ? root : target.getParent());
                Resource resource = new ClassPathResource("agentscope/workspace/" + seed);
                try (InputStream in = resource.getInputStream()) {
                    Files.writeString(target, new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            } catch (IOException e) {
                log.warn("初始化工作区种子失败 seed={} workspace={}: {}", seed, root, e.getMessage());
            }
        }
    }

    /** 读取受审计的 tools.json；解析失败返回空策略（不设 allow）。 */
    public ToolsConfig toolsConfig() {
        try (InputStream in = new ClassPathResource("agentscope/workspace/tools.json").getInputStream()) {
            return MAPPER.readValue(in, ToolsConfig.class);
        } catch (IOException e) {
            log.warn("读取 tools.json 失败，改用默认拒绝高危项策略: {}", e.getMessage());
            ToolsConfig fallback = new ToolsConfig();
            fallback.setDefaultToolsEnabled(true);
            fallback.setStrictAllow(false);
            fallback.setDeny(List.of("memory_save", "task_cancel"));
            return fallback;
        }
    }
}
