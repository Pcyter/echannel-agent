package com.nxch.agent.app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 应用配置。所有可调项集中在此，避免散落 @Value。
 */
@ConfigurationProperties(prefix = "agent")
public class AgentProperties {

    /** 当前环境：local / beta / prod */
    private String env = "local";

    private final Guard guard = new Guard();
    private final Model model = new Model();
    private final Session session = new Session();
    private final Dialogue dialogue = new Dialogue();
    private final Approval approval = new Approval();
    private final Tools tools = new Tools();

    public String getEnv() {
        return env;
    }

    public void setEnv(String env) {
        this.env = env;
    }

    public Guard getGuard() {
        return guard;
    }

    public Model getModel() {
        return model;
    }

    public Session getSession() {
        return session;
    }

    public Dialogue getDialogue() {
        return dialogue;
    }

    public Approval getApproval() {
        return approval;
    }

    public Tools getTools() {
        return tools;
    }

    public static class Guard {
        /** 默认数据分级，L1 表示脱敏后可出网 */
        private String defaultClass = "L1";
        /** 单次出网载荷上限（字节） */
        private int maxPayloadBytes = 32768;

        public String getDefaultClass() {
            return defaultClass;
        }

        public void setDefaultClass(String defaultClass) {
            this.defaultClass = defaultClass;
        }

        public int getMaxPayloadBytes() {
            return maxPayloadBytes;
        }

        public void setMaxPayloadBytes(int maxPayloadBytes) {
            this.maxPayloadBytes = maxPayloadBytes;
        }
    }

    public static class Model {
        /** mock / dashscope / ollama / agnes / newland */
        private String provider = "mock";
        /**
         * 单次模型调用的输出上限（token）。思维链类通道需要更大余量，按 profile 覆盖，
         * 见 application-newland.yml；缺省保持 1024 不影响其他通道。
         */
        private int maxTokens = 1024;
        private final DashScope dashscope = new DashScope();
        private final Ollama ollama = new Ollama();
        private final Agnes agnes = new Agnes();
        private final Newland newland = new Newland();

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public int getMaxTokens() {
            return maxTokens;
        }

        public void setMaxTokens(int maxTokens) {
            this.maxTokens = maxTokens;
        }

        public DashScope getDashscope() {
            return dashscope;
        }

        public Ollama getOllama() {
            return ollama;
        }

        public Agnes getAgnes() {
            return agnes;
        }

        public Newland getNewland() {
            return newland;
        }
    }

    public static class DashScope {
        private String baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1";
        private String apiKey = "";
        private String model = "qwen-plus";

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }
    }

    public static class Ollama {
        private String baseUrl = "http://localhost:11434";
        private String model = "qwen2.5:7b";

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }
    }

    public static class Agnes {
        /** Anthropic Messages 协议兼容端点（含 /v1 前缀，网关拼接 /messages） */
        private String baseUrl = "https://api.agnes-ai.cn/v1";
        /** 从环境变量 AGNES_API_KEY 注入，禁止入库 */
        private String apiKey = "";
        private String model = "agnes-3.0-flash";
        private String anthropicVersion = "2023-06-01";

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getAnthropicVersion() {
            return anthropicVersion;
        }

        public void setAnthropicVersion(String anthropicVersion) {
            this.anthropicVersion = anthropicVersion;
        }
    }

    public static class Newland {
        /** 内部 Anthropic 兼容代理端点（不含 /v1/messages 后缀） */
        private String baseUrl = "http://172.32.150.226:4000";
        /** 从环境变量 NEWLAND_AUTH_TOKEN 注入，Bearer 鉴权，禁止入库 */
        private String authToken = "";
        private String model = "newland-coding";
        private String anthropicVersion = "2023-06-01";
        /** 读超时（毫秒），内部代理长任务场景默认 50 分钟，对应 API_TIMEOUT_MS */
        private long timeoutMs = 3_000_000L;
        /** 输出被截断时的单次重试上限；该通道模型必先输出思维链，需留足余量 */
        private int retryMaxTokens = 8192;

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getAuthToken() {
            return authToken;
        }

        public void setAuthToken(String authToken) {
            this.authToken = authToken;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getAnthropicVersion() {
            return anthropicVersion;
        }

        public void setAnthropicVersion(String anthropicVersion) {
            this.anthropicVersion = anthropicVersion;
        }

        public long getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(long timeoutMs) {
            this.timeoutMs = timeoutMs;
        }

        public int getRetryMaxTokens() {
            return retryMaxTokens;
        }

        public void setRetryMaxTokens(int retryMaxTokens) {
            this.retryMaxTokens = retryMaxTokens;
        }
    }

    public static class Session {
        /** memory / redis */
        private String store = "memory";
        private long ttlMinutes = 120;

        public String getStore() {
            return store;
        }

        public void setStore(String store) {
            this.store = store;
        }

        public long getTtlMinutes() {
            return ttlMinutes;
        }

        public void setTtlMinutes(long ttlMinutes) {
            this.ttlMinutes = ttlMinutes;
        }
    }

    public static class Dialogue {
        /** 规划时注入模型的最近会话消息条数 */
        private int historyRounds = 10;

        /**
         * 单轮对话的整体超时秒数。带思维链的通道一次调用就可能几十秒，
         * 且 ReAct 一轮可能调用多次模型，默认 180 秒；上限 600 秒。
         */
        private int timeoutSeconds = 180;

        public int getHistoryRounds() {
            return historyRounds;
        }

        public void setHistoryRounds(int historyRounds) {
            this.historyRounds = historyRounds;
        }

        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public void setTimeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
        }

        /** 收敛到 [30,600]，避免误配成 0 或无限等待。 */
        public int effectiveTimeoutSeconds() {
            if (timeoutSeconds < 30) {
                return 30;
            }
            return Math.min(timeoutSeconds, 600);
        }
    }

    public static class Approval {
        private long timeoutMinutes = 10;

        public long getTimeoutMinutes() {
            return timeoutMinutes;
        }

        public void setTimeoutMinutes(long timeoutMinutes) {
            this.timeoutMinutes = timeoutMinutes;
        }
    }

    public static class Tools {
        private final ConfigSnapshot configSnapshot = new ConfigSnapshot();

        public ConfigSnapshot getConfigSnapshot() {
            return configSnapshot;
        }
    }

    public static class ConfigSnapshot {
        private boolean allowDemo = true;

        public boolean isAllowDemo() {
            return allowDemo;
        }

        public void setAllowDemo(boolean allowDemo) {
            this.allowDemo = allowDemo;
        }
    }
}
