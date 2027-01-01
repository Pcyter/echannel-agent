package com.nxch.agent.rdmp.auth;

import com.nxch.agent.rdmp.config.PasswordPolicy;
import com.nxch.agent.rdmp.service.BizException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PasswordPolicyTest {

    @Test
    void 合法密码边界通过() {
        assertThatCode(() -> PasswordPolicy.requireValid("abc12345")).doesNotThrowAnyException();
        assertThatCode(() -> PasswordPolicy.requireValid("A" + "1".repeat(63))).doesNotThrowAnyException();
    }

    @Test
    void 内置默认密码不满足改密策略() {
        assertThatThrownBy(() -> PasswordPolicy.requireValid("123456"))
                .isInstanceOf(BizException.class)
                .extracting("code").isEqualTo(1006);
    }

    @Test
    void 弱密码各项被拒() {
        for (String weak : new String[]{null, "", "abc1234", "abcdefgh", "12345678", "a".repeat(65)}) {
            assertThatThrownBy(() -> PasswordPolicy.requireValid(weak))
                    .isInstanceOf(BizException.class)
                    .extracting("code").isEqualTo(1006);
        }
    }
}
