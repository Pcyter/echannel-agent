package com.nxch.agent.rdmp.auth;

import com.nxch.agent.common.auth.RoleGateInterceptor;
import org.springframework.stereotype.Component;

/**
 * 强制改密与角色权限校验（配合 AuthFilter 使用）。
 * 4b.1 起逻辑下沉 common（{@link RoleGateInterceptor}），本类只保留 rdmp 侧 bean 身份；
 * 拒绝以 {@code AuthDeniedException} 抛出，由 GlobalExceptionHandler 渲染既有信封——
 * 错误码 1013/1015/1016 与迁移前零变化。
 */
@Component
public class AuthInterceptor extends RoleGateInterceptor {
}
