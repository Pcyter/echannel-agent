package com.nxch.agent.common.startup;

/**
 * 启动报告的唯一格式化入口：方框展示 + {@code service.started} 固定字段行。
 *
 * <p>只依赖 JDK：Spring 的生命周期取值（环境、WebServer、耗时）由 {@link StartupReportPrinter} 负责，
 * 回退规则可以脱离容器直接单测。方框给人看，{@code service.started} 行给脚本检索，
 * 字段顺序固定，改动即破坏运维脚本的检索口径。</p>
 */
public final class StartupReport {

    /** 方框内部宽度（按半角计），与原先单服务实现保持一致，避免五个服务样式漂移。 */
    private static final int LINE_WIDTH = 60;

    /** 启动报告行的固定前缀，也是运维检索的锚点。 */
    static final String EVENT = "service.started";

    private StartupReport() {
    }

    /**
     * 拼装启动报告：方框（服务名、耗时、profile、端口）+ 一行固定字段。
     *
     * @param configuredName       {@code spring.application.name} 的配置值，可为空白
     * @param mainApplicationClass 入口类，服务名缺失时取它的简单类名
     * @param port                 运行时实际监听端口，非正数视为未知
     * @param activeProfiles       生效 profile，空数组视为 default
     * @param costMs               到应用就绪的耗时，负数归零
     * @return 可直接交给 {@code log.info} 的完整消息
     */
    public static String render(String configuredName,
                                Class<?> mainApplicationClass,
                                int port,
                                String[] activeProfiles,
                                long costMs) {
        String name = name(configuredName, mainApplicationClass);
        String profiles = profiles(activeProfiles);
        long cost = cost(costMs);

        StringBuilder box = new StringBuilder(256);
        box.append('\n');
        box.append(rule());
        box.append(row("  " + name + " 启动成功 (Started in " + duration(cost) + ")"));
        if (!"default".equals(profiles)) {
            box.append(row("  Profile : " + profiles));
        }
        box.append(row("  Port    : " + port(port)));
        box.append(rule());
        box.append(EVENT)
                .append(" name=").append(name)
                .append(" port=").append(port(port))
                .append(" profiles=").append(profiles)
                .append(" costMs=").append(cost);
        return box.toString();
    }

    private static String name(String configuredName, Class<?> mainApplicationClass) {
        String name = configuredName == null ? "" : configuredName.trim();
        if (!name.isEmpty()) {
            return name;
        }
        if (mainApplicationClass != null && !mainApplicationClass.getSimpleName().isBlank()) {
            return mainApplicationClass.getSimpleName();
        }
        return "application";
    }

    private static String port(int port) {
        return port > 0 ? String.valueOf(port) : "unknown";
    }

    private static String profiles(String[] activeProfiles) {
        if (activeProfiles == null || activeProfiles.length == 0) {
            return "default";
        }
        StringBuilder joined = new StringBuilder();
        for (String profile : activeProfiles) {
            if (profile == null || profile.isBlank()) {
                continue;
            }
            if (!joined.isEmpty()) {
                joined.append(',');
            }
            joined.append(profile.trim());
        }
        return joined.isEmpty() ? "default" : joined.toString();
    }

    private static long cost(long costMs) {
        return Math.max(costMs, 0L);
    }

    private static String rule() {
        return "+" + "-".repeat(LINE_WIDTH) + "+\n";
    }

    private static String row(String text) {
        int pad = Math.max(0, LINE_WIDTH - displayWidth(text));
        return "|" + text + " ".repeat(pad) + "|\n";
    }

    /** 中文按两格宽计算，保证方框右边界对齐。 */
    private static int displayWidth(String text) {
        int width = 0;
        for (int i = 0; i < text.length(); i++) {
            width += text.charAt(i) > 0x7F ? 2 : 1;
        }
        return width;
    }

    private static String duration(long costMs) {
        if (costMs < 1000) {
            return costMs + "ms";
        }
        double seconds = costMs / 1000.0;
        if (seconds < 60) {
            return String.format("%.1fs", seconds);
        }
        return (long) (seconds / 60) + "m " + (long) (seconds % 60) + "s";
    }
}
