package com.nxch.agent.core.guard;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DefaultMaskerTest {

    private final DefaultMasker masker = new DefaultMasker();

    @Test
    void masksMobile() {
        MaskedPayload payload = masker.mask("用户 13812345678 登录失败");
        assertThat(payload.content()).contains("138****5678");
        assertThat(payload.content()).doesNotContain("13812345678");
        assertThat(payload.maskedFields()).contains("mobile");
    }

    @Test
    void masksIdCard() {
        MaskedPayload payload = masker.mask("身份证 640102199001011234 校验失败");
        assertThat(payload.content()).doesNotContain("640102199001011234");
        assertThat(payload.maskedFields()).contains("idCard");
    }

    @Test
    void masksJwt() {
        String jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abcdefghijklmnop";
        MaskedPayload payload = masker.mask("Authorization: " + jwt);
        assertThat(payload.content()).doesNotContain(jwt);
        assertThat(payload.content()).contains("jwt:sha256:");
        assertThat(payload.maskedFields()).contains("jwt");
    }

    @Test
    void masksAccessKey() {
        MaskedPayload payload = masker.mask("access_key=AKIAIOSFODNN7EXAMPLE");
        assertThat(payload.content()).doesNotContain("AKIAIOSFODNN7EXAMPLE");
        assertThat(payload.content()).contains("<redacted>");
        assertThat(payload.maskedFields()).contains("secret");
    }

    @Test
    void masksPrivateIp() {
        MaskedPayload payload = masker.mask("连接 10.12.33.45 超时");
        assertThat(payload.content()).contains("10.12.33.*");
        assertThat(payload.maskedFields()).contains("privateIp");
    }

    @Test
    void plainTextIsLevelZero() {
        MaskedPayload payload = masker.mask("服务启动完成");
        assertThat(payload.dataClass()).isEqualTo(DataClass.L0);
        assertThat(payload.maskedFields()).isEmpty();
    }
}
