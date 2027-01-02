package com.nxch.agent.app.auth;

import com.nxch.agent.common.auth.RoleGateInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * app 侧拦截器注册（4b.3/4b.4）：仅对全局技能管理员接口挂 {@link RoleGateInterceptor}，
 * 与 {@code AdminSkillsAuthFilter} 的强制路径严格一致；既有
 * {@code /api/v1/admin/health/summary}、{@code /api/v1/admin/tools} 维持无 Bearer 软约束不变。
 * 提供强制改密门禁（1015）与登录兜底（1013）；角色判定由
 * {@code GlobalSkillAdminService.requireAdmin} 承担（ADMIN 放行、USER 拒绝、内部通道放行维护写）。
 * 对话全链路不挂该拦截器，维持 X-User-Id 软约束不变。
 *
 * <p>rdmp 服务通过子类 {@code AuthInterceptor} 注册本拦截器；app 不依赖 rdmp 模块，
 * 因此在此直接注册 common 基类实例，避免缺少 RoleGateInterceptor Bean。</p>
 */
@Configuration
public class AdminSkillsWebConfig implements WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RoleGateInterceptor())
                .addPathPatterns("/api/v1/admin/skills", "/api/v1/admin/skills/**");
    }
}
