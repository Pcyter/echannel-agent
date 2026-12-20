package com.nxch.agent.config.log;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LogMaskerTest {

    @Test
    void masksIdCard() {
        String out = LogMasker.mask("身份证 640102199001011234 校验失败");
        assertThat(out).doesNotContain("640102199001011234");
        assertThat(out).contains("640*************34");
    }

    @Test
    void masksMobile() {
        String out = LogMasker.mask("用户 13812345678 登录失败");
        assertThat(out).doesNotContain("13812345678");
        assertThat(out).contains("138****5678");
    }

    @Test
    void masksLandline() {
        String out = LogMasker.mask("电话 0951-12345678 无法接通");
        assertThat(out).doesNotContain("12345678");
    }

    @Test
    void masksLabelledName() {
        String out = LogMasker.mask("姓名：张三丰 提交申请");
        assertThat(out).doesNotContain("张三丰");
        assertThat(out).contains("张**");
    }

    @Test
    void masksLabelledAddress() {
        String out = LogMasker.mask("地址：宁夏银川市金凤区北京中路 123 号");
        assertThat(out).doesNotContain("宁夏银川市金凤区北京中路");
        assertThat(out).contains("宁夏银川市金****");
    }

    @Test
    void masksLabelledPhone() {
        String out = LogMasker.mask("phone=13812345678");
        assertThat(out).doesNotContain("13812345678");
    }

    @Test
    void plainTextUnchanged() {
        String out = LogMasker.mask("服务启动完成，端口 8081");
        assertThat(out).isEqualTo("服务启动完成，端口 8081");
    }
}
