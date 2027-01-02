package com.nxch.agent.runtime.profile;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 用户级长期画像记忆配置。
 *
 * <p>本地与测试缺省使用进程内 memory；生产由 application-prod.yml 显式切到 redis。
 * 配置键固定为 {@code agent.profile-memory.*}，独立于会话与 Harness 状态生命周期。</p>
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "agent.profile-memory")
public class ProfileMemoryProperties {

    /** 总开关；关闭后不注入、不保存、不提供管理写入。 */
    private boolean enabled = true;

    /** 存储后端：memory / redis。 */
    private String store = "memory";

    /** Redis 独立 key 前缀，不得复用会话或 Harness key。 */
    private String keyPrefix = "nxch:agent:user-profile:";

    /** 画像 key 的独立 TTL（天），仅写入成功后续期。 */
    private int ttlDays = 365;

    /** 单用户最大事实条目数。 */
    private int maxFacts = 20;

    /** 单值最大字符数；用户明确保存的超长内容拒绝整条，不静默截断。 */
    private int maxValueChars = 200;

    /** 注入系统提示的最大字符数。 */
    private int maxInjectedChars = 1200;

    /** 技术栈短列表最大项数。 */
    private int maxTechStackItems = 10;

    /** 模型自动捕获开关；首期固定关闭，只接受显式指令。 */
    private boolean autoCapture = false;

    /** 序列化 value 建议上限（字节）。 */
    private int maxSerializedBytes = 16 * 1024;

    public boolean isRedisStore() {
        return "redis".equalsIgnoreCase(store);
    }
}
