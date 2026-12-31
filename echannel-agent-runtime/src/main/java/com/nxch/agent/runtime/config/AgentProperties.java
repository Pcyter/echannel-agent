package com.nxch.agent.runtime.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * 应用配置。所有可调项集中在此，避免散落 @Value。
 * 用 record + 构造绑定：字段不可变、无 getter/setter 样板；配置键与默认值与原类逐项一致，
 * 缺省值集中写在紧凑构造器里（缺项时 Binder 传 null/0，由构造器归一）。
 */
@ConfigurationProperties(prefix = "agent")
public record AgentProperties(String env, Guard guard, Model model, Session session,
                              Dialogue dialogue, Decomposition decomposition, Harness harness) {

    public AgentProperties {
        env = env == null || env.isBlank() ? "local" : env;
        guard = guard == null ? new Guard(null, 0) : guard;
        model = model == null ? new Model(null, 0, null, null, null, null) : model;
        session = session == null ? new Session(null, 0) : session;
        dialogue = dialogue == null ? new Dialogue(0, 0, true, true, null, 0) : dialogue;
        decomposition = decomposition == null ? new Decomposition(null, 0, 0, 0) : decomposition;
        harness = harness == null ? new Harness(null, null, null, null, 0, 0, 0,
                null, null, 0, null, null, null, null, null, null) : harness;
    }

    /** 全默认值实例：等价于"配置里什么都没写"（生产默认开启沙箱）。 */
    public static AgentProperties defaults() {
        return new AgentProperties(null, null, null, null, null, null, null);
    }

    /** 测试默认值：无 Docker 后端时关闭沙箱执行，其余 Harness 能力与生产默认一致。 */
    public static AgentProperties testDefaults() {
        AgentProperties base = defaults();
        Harness h = base.harness();
        Harness noSandbox = new Harness(h.mode(), h.workspace(), h.planModeEnabled(), h.taskListEnabled(),
                h.compactionTriggerMessages(), h.compactionKeepMessages(), h.toolResultEvictionChars(),
                h.sandboxImage(), h.sandboxIsolationScope(), h.sandboxTimeoutSeconds(),
                h.stateKeyPrefix(), h.snapshotKeyPrefix(), h.executionGuardKeyPrefix(),
                false, h.memoryHooksEnabled(), h.distributedEnabled());
        return new AgentProperties(base.env(), base.guard(), base.model(), base.session(),
                base.dialogue(), base.decomposition(), noSandbox);
    }

    /** 默认数据分级与单次出网载荷上限（字节）。 */
    public record Guard(String defaultClass, int maxPayloadBytes) {
        public Guard {
            defaultClass = defaultClass == null || defaultClass.isBlank() ? "L1" : defaultClass;
            maxPayloadBytes = maxPayloadBytes == 0 ? 32768 : maxPayloadBytes;
        }
    }

    /** 模型通道选择与各通道参数。provider：mock / dashscope / ollama / agnes / newland。 */
    public record Model(String provider, int maxTokens, DashScope dashscope, Ollama ollama,
                        Agnes agnes, Newland newland) {
        public Model {
            provider = provider == null || provider.isBlank() ? "mock" : provider;
            maxTokens = maxTokens == 0 ? 1024 : maxTokens;
            dashscope = dashscope == null ? new DashScope(null, null, null) : dashscope;
            ollama = ollama == null ? new Ollama(null, null) : ollama;
            agnes = agnes == null ? new Agnes(null, null, null, null) : agnes;
            newland = newland == null ? new Newland(null, null, null, null, 0, 0) : newland;
        }
    }

    public record DashScope(String baseUrl, String apiKey, String model) {
        public DashScope {
            baseUrl = text(baseUrl, "https://dashscope.aliyuncs.com/compatible-mode/v1");
            apiKey = text(apiKey, "");
            model = text(model, "qwen-plus");
        }
    }

    public record Ollama(String baseUrl, String model) {
        public Ollama {
            baseUrl = text(baseUrl, "http://localhost:11434");
            model = text(model, "qwen2.5:7b");
        }
    }

    /** Anthropic Messages 协议兼容端点（含 /v1 前缀，网关拼接 /messages）。 */
    public record Agnes(String baseUrl, String apiKey, String model, String anthropicVersion) {
        public Agnes {
            baseUrl = text(baseUrl, "https://api.agnes-ai.cn/v1");
            apiKey = text(apiKey, "");
            model = text(model, "agnes-3.0-flash");
            anthropicVersion = text(anthropicVersion, "2023-06-01");
        }
    }

    /** 内部 Anthropic 兼容代理端点（不含 /v1/messages 后缀），Bearer 鉴权。 */
    public record Newland(String baseUrl, String authToken, String model, String anthropicVersion,
                          long timeoutMs, int retryMaxTokens) {
        public Newland {
            baseUrl = text(baseUrl, "");
            authToken = text(authToken, "");
            model = text(model, "newland-coding");
            anthropicVersion = text(anthropicVersion, "2023-06-01");
            timeoutMs = timeoutMs == 0 ? 3_000_000L : timeoutMs;
            retryMaxTokens = retryMaxTokens == 0 ? 8192 : retryMaxTokens;
        }
    }

    /** store：memory / redis。 */
    public record Session(String store, long ttlMinutes) {
        public Session {
            store = text(store, "memory");
            ttlMinutes = ttlMinutes == 0 ? 120 : ttlMinutes;
        }
    }

    public record Dialogue(int historyRounds, int timeoutSeconds,
                           Boolean entityResolutionEnabled, Boolean pendingTurnEnabled,
                           Boolean interjectionEnabled, int interjectionQueueCapacity) {
        /** 兼容旧构造点：插话配置取默认值。 */
        public Dialogue(int historyRounds, int timeoutSeconds,
                        Boolean entityResolutionEnabled, Boolean pendingTurnEnabled) {
            this(historyRounds, timeoutSeconds, entityResolutionEnabled, pendingTurnEnabled, null, 0);
        }

        @ConstructorBinding
        public Dialogue {
            historyRounds = historyRounds == 0 ? 10 : historyRounds;
            timeoutSeconds = timeoutSeconds == 0 ? 180 : timeoutSeconds;
            entityResolutionEnabled = entityResolutionEnabled == null ? Boolean.TRUE : entityResolutionEnabled;
            pendingTurnEnabled = pendingTurnEnabled == null ? Boolean.TRUE : pendingTurnEnabled;
            interjectionEnabled = interjectionEnabled == null ? Boolean.TRUE : interjectionEnabled;
            interjectionQueueCapacity = interjectionQueueCapacity <= 0 ? 8 : interjectionQueueCapacity;
        }

        public boolean isEntityResolutionEnabled() {
            return Boolean.TRUE.equals(entityResolutionEnabled);
        }

        public boolean isPendingTurnEnabled() {
            return Boolean.TRUE.equals(pendingTurnEnabled);
        }

        public boolean isInterjectionEnabled() {
            return Boolean.TRUE.equals(interjectionEnabled);
        }

        /** 收敛到 [30,600]，避免误配成 0 或无限等待。 */
        public int effectiveTimeoutSeconds() {
            return Math.min(Math.max(timeoutSeconds, 30), 600);
        }
    }

    /** 需求查询结果的大模型结构化解构参数；默认关闭，需真实模型通道再开启。 */
    public record Decomposition(Boolean enabled, int maxItems, int timeoutSeconds, int maxTokens) {
        public Decomposition {
            enabled = enabled == null ? Boolean.FALSE : enabled;
            maxItems = maxItems == 0 ? 10 : Math.min(Math.max(maxItems, 1), 20);
            timeoutSeconds = timeoutSeconds == 0 ? 20 : Math.min(Math.max(timeoutSeconds, 5), 180);
            maxTokens = maxTokens == 0 ? 4096 : maxTokens;
        }

        public boolean isEnabled() {
            return Boolean.TRUE.equals(enabled);
        }

        /** 解构输出上限不低于对话通道上限，避免思维链模型被过小预算截断。 */
        public int effectiveMaxTokens(int modelMaxTokens) {
            return Math.max(maxTokens, modelMaxTokens);
        }
    }

    /** HarnessAgent 工程能力配置；mode=legacy 为紧急回滚开关，仅保留既有 ReActAgent 装配。 */
    public record Harness(String mode, String workspace, Boolean planModeEnabled,
                          Boolean taskListEnabled, int compactionTriggerMessages,
                          int compactionKeepMessages, int toolResultEvictionChars,
                          String sandboxImage, String sandboxIsolationScope, int sandboxTimeoutSeconds,
                          String stateKeyPrefix, String snapshotKeyPrefix, String executionGuardKeyPrefix,
                          Boolean sandboxEnabled, Boolean memoryHooksEnabled, Boolean distributedEnabled) {

        public Harness {
            mode = mode == null || mode.isBlank() ? "harness" : mode;
            workspace = text(workspace, "./.agentscope/workspace");
            planModeEnabled = planModeEnabled == null ? Boolean.TRUE : planModeEnabled;
            taskListEnabled = taskListEnabled == null ? Boolean.TRUE : taskListEnabled;
            compactionTriggerMessages = compactionTriggerMessages == 0 ? 20 : compactionTriggerMessages;
            compactionKeepMessages = compactionKeepMessages == 0 ? 10 : compactionKeepMessages;
            toolResultEvictionChars = toolResultEvictionChars == 0 ? 80_000 : toolResultEvictionChars;
            sandboxImage = text(sandboxImage, "ubuntu:24.04");
            sandboxIsolationScope = text(sandboxIsolationScope, "SESSION");
            sandboxTimeoutSeconds = sandboxTimeoutSeconds == 0 ? 300 : sandboxTimeoutSeconds;
            stateKeyPrefix = text(stateKeyPrefix, "nxch:agent:state:");
            snapshotKeyPrefix = text(snapshotKeyPrefix, "nxch:agent:snapshot:");
            executionGuardKeyPrefix = text(executionGuardKeyPrefix, "nxch:agent:sandbox-lock:");
            sandboxEnabled = sandboxEnabled == null ? Boolean.TRUE : sandboxEnabled;
            // MEMORY.md 未经 agent.guard 脱敏前不启用长期记忆写入，只保留压缩与会话日志（design D4）
            memoryHooksEnabled = memoryHooksEnabled == null ? Boolean.FALSE : memoryHooksEnabled;
            distributedEnabled = distributedEnabled == null ? Boolean.FALSE : distributedEnabled;
        }

        public boolean isHarnessMode() {
            return "harness".equalsIgnoreCase(mode);
        }

        public boolean isPlanModeEnabled() {
            return Boolean.TRUE.equals(planModeEnabled);
        }

        public boolean isTaskListEnabled() {
            return Boolean.TRUE.equals(taskListEnabled);
        }

        public boolean isSandboxEnabled() {
            return Boolean.TRUE.equals(sandboxEnabled);
        }

        public boolean isMemoryHooksEnabled() {
            return Boolean.TRUE.equals(memoryHooksEnabled);
        }

        public boolean isDistributedEnabled() {
            return Boolean.TRUE.equals(distributedEnabled);
        }
    }

    private static String text(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
