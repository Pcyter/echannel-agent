package com.nxch.agent.rdmp.config;

import com.nxch.agent.rdmp.service.BizException;

/** 密码策略：8–64 位且同时包含字母与数字。内置初始密码由初始化器直接回填，不走本策略。 */
public final class PasswordPolicy {

    private PasswordPolicy() {
    }

    public static void requireValid(String password) {
        if (password == null || password.length() < 8 || password.length() > 64
                || !hasLetter(password) || !hasDigit(password)) {
            throw new BizException(1006, "密码须为 8–64 位且同时包含字母与数字");
        }
    }

    private static boolean hasLetter(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isLetter(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasDigit(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isDigit(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
