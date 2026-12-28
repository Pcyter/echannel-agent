package com.nxch.agent.common.startup;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 启动报告单测：方框与固定字段行同一条消息，字段顺序与四个回退分支各自成立。
 *
 * <p>只验纯函数，不启动容器：端口未知、profile 为空、服务名缺失这些分支在真实进程里很难构造，
 * 把它们锁在单测里，冒烟只核对「有没有输出、值对不对」。</p>
 */
class StartupReportTest {

    /** 用于验证服务名缺失时回退入口类简单名。 */
    static class DemoApplication {
    }

    @Test
    @DisplayName("方框后固定字段行按 name/port/profiles/costMs 顺序拼装")
    void rendersFixedFieldOrder() {
        String report = StartupReport.render("echannel-agent", DemoApplication.class, 8081,
                new String[]{"newland"}, 8321L);

        assertThat(reportLine(report))
                .isEqualTo("service.started name=echannel-agent port=8081 profiles=newland costMs=8321");
        assertThat(report).contains("echannel-agent 启动成功 (Started in 8.3s)");
        assertThat(report).contains("  Profile : newland");
        assertThat(report).contains("  Port    : 8081");
    }

    @Test
    @DisplayName("方框内省去 default profile 行，固定字段行仍显式写出 profiles=default")
    void hidesDefaultProfileInBox() {
        String report = StartupReport.render("app", DemoApplication.class, 8081, new String[0], 500L);

        assertThat(report).doesNotContain("Profile :");
        assertThat(reportLine(report)).contains(" profiles=default ");
        assertThat(report).contains("Started in 500ms");
    }

    @Test
    @DisplayName("服务名为空白时回退入口类简单名")
    void fallsBackToMainClassSimpleName() {
        assertThat(reportLine(StartupReport.render("  ", DemoApplication.class, 8081,
                new String[]{"newland"}, 1L)))
                .isEqualTo("service.started name=DemoApplication port=8081 profiles=newland costMs=1");
        assertThat(reportLine(StartupReport.render(null, DemoApplication.class, 8081,
                new String[]{"newland"}, 1L)))
                .isEqualTo("service.started name=DemoApplication port=8081 profiles=newland costMs=1");
    }

    @Test
    @DisplayName("服务名与入口类都缺失时回退 application")
    void fallsBackToApplicationWhenEverythingMissing() {
        assertThat(reportLine(StartupReport.render(null, null, 8081, new String[]{"newland"}, 1L)))
                .isEqualTo("service.started name=application port=8081 profiles=newland costMs=1");
    }

    @Test
    @DisplayName("端口非正数标注 unknown，不填 0")
    void rendersUnknownPort() {
        assertThat(reportLine(StartupReport.render("app", DemoApplication.class, 0,
                new String[]{"newland"}, 1L)))
                .contains(" port=unknown ");
        assertThat(reportLine(StartupReport.render("app", DemoApplication.class, -1,
                new String[]{"newland"}, 1L)))
                .contains(" port=unknown ");
    }

    @Test
    @DisplayName("profile 为空或全空白时回落 default，多个 profile 以逗号连接")
    void rendersProfiles() {
        assertThat(reportLine(StartupReport.render("app", DemoApplication.class, 8081, null, 1L)))
                .contains(" profiles=default ");
        assertThat(reportLine(StartupReport.render("app", DemoApplication.class, 8081,
                new String[]{" ", ""}, 1L)))
                .contains(" profiles=default ");
        assertThat(reportLine(StartupReport.render("app", DemoApplication.class, 8081,
                new String[]{"prod", "newland"}, 1L)))
                .contains(" profiles=prod,newland ");
    }

    @Test
    @DisplayName("耗时负数归零，不出现负 costMs")
    void rendersNonNegativeCost() {
        assertThat(reportLine(StartupReport.render("app", DemoApplication.class, 8081,
                new String[]{"newland"}, -5L)))
                .endsWith("costMs=0");
    }

    private static String reportLine(String report) {
        return report.lines()
                .filter(line -> line.startsWith(StartupReport.EVENT))
                .reduce((previous, current) -> current)
                .orElse("");
    }
}
