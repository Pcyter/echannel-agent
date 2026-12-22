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
    void masksMobileWithPhoneLabel() {
        String out = LogMasker.mask("phone=13812345678");
        assertThat(out).doesNotContain("13812345678");
        assertThat(out).contains("138****5678");
    }

    @Test
    void masksMobileWithoutLabel() {
        // 无标签的真手机号同样必须脱敏——宁可误伤不可漏脱敏
        String out = LogMasker.mask("联系 13812345678 处理");
        assertThat(out).doesNotContain("13812345678");
        assertThat(out).contains("138****5678");
    }

    @Test
    void keepsBusinessIdNotMistakenAsMobile() {
        // 业务 ID 与手机号同为 11 位纯数字，不能误伤——影响排障取证
        assertThat(LogMasker.mask("订单号 13800138000 已发货")).contains("13800138000");
        assertThat(LogMasker.mask("流水号=13800138000")).contains("13800138000");
        assertThat(LogMasker.mask("reqId: 13800138000")).contains("13800138000");
        assertThat(LogMasker.mask("traceId=13800138000 span")).contains("13800138000");
        assertThat(LogMasker.mask("库存 SKU 13800138000")).contains("13800138000");
    }

    @Test
    void idLabelDoesNotShieldFollowingMobile() {
        // ID 标签只豁免紧邻其后的数字；后续独立出现的手机号仍要脱敏
        String out = LogMasker.mask("订单号 13800138000 联系人 13812345678");
        assertThat(out).contains("13800138000");
        assertThat(out).contains("138****5678");
        assertThat(out).doesNotContain("13812345678");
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
