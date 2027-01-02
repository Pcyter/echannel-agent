package com.nxch.agent.runtime.skill;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** SkillLocks 单例装配：JVM 内 striped lock 全局共享一份即可（多副本场景替换为 Redis 锁实现，见 design D5）。 */
@Configuration
public class SkillLockConfiguration {

    @Bean
    public SkillLocks skillLocks() {
        return new SkillLocks();
    }
}
