package com.nxch.agent.app.dialogue;

import java.util.List;
import java.util.Map;

/**
 * 面向用户的文案映射：把内部标识（授权结果、上游错误码、通道异常）翻成中文可读原因 + 下一步建议。
 *
 * <p>集中在此处的理由：运行时有 5 处降级分支各自拼字符串，散开写必然漂移，也让"用户可见文本不出现内部术语"
 * 无法用一条测试兜住。内部原因仍写入日志与证据，供开发定位。</p>
 */
public final class UserFacingText {

    /** 字段键 -> 中文标签；未登记时退回原键（便于发现遗漏）。 */
    private static final Map<String, String> FIELD_LABELS = Map.ofEntries(
            Map.entry("title", "需求标题"),
            Map.entry("priority", "优先级"),
            Map.entry("type", "需求类型"),
            Map.entry("id", "需求编号"),
            Map.entry("remark", "审批意见"),
            Map.entry("status", "状态"),
            Map.entry("keyword", "关键词"),
            Map.entry("page", "页码"),
            Map.entry("size", "每页条数"),
            Map.entry("projectId", "所属项目"),
            Map.entry("projectCode", "项目编码"),
            Map.entry("name", "项目名称"),
            Map.entry("description", "项目描述"));

    /** 工具名 -> 中文动作名。 */
    private static final Map<String, String> ACTION_NAMES = Map.ofEntries(
            Map.entry("rdmp_requirement_create", "新增需求"),
            Map.entry("rdmp_requirement_query", "查询需求"),
            Map.entry("rdmp_requirement_approve", "审批需求"),
            Map.entry("rdmp_project_create", "创建项目"),
            Map.entry("rdmp_project_query", "查询项目"),
            Map.entry("rdmp_project_archive", "归档项目"),
            Map.entry("read_config_snapshot", "读取配置快照"),
            Map.entry("summarize_log", "日志摘要"));

    private UserFacingText() {
    }

    /** 字段中文标签。 */
    public static String fieldLabel(String field) {
        if (field == null || field.isBlank()) {
            return "该字段";
        }
        return FIELD_LABELS.getOrDefault(field, field);
    }

    /** 工具中文动作名。 */
    public static String actionName(String tool) {
        if (tool == null || tool.isBlank()) {
            return "本次操作";
        }
        return ACTION_NAMES.getOrDefault(tool, "本次操作");
    }

    /**
     * 内部原因 -> 用户可读提示（发生了什么 + 可以怎么做 + 追踪号）。
     *
     * <p>判定顺序从具体到笼统：先看授权与参数，再看业务码，最后才落到通道与兜底，避免具体错误被泛化文案吞掉。</p>
     *
     * @param internalReason 内部标识，仅用于匹配，不会出现在返回值中
     * @param traceId        追踪号，为空或「-」时不追加
     */
    public static String reason(String internalReason, String traceId) {
        String body = classify(internalReason);
        if (traceId == null || traceId.isBlank() || "-".equals(traceId.trim())) {
            return body;
        }
        return body + "（追踪号：" + traceId.trim() + "）";
    }

    /**
     * 内部原因 -> 短标签（用于降级提示的标题位），不带技术细节。
     */
    public static String category(String internalReason) {
        String s = internalReason == null ? "" : internalReason.trim();
        if (isOutputIncomplete(s)) {
            return "回答被截断";
        }
        if (s.contains("ToolNotAllowed")) {
            return "需要授权";
        }
        if (s.contains("ToolCallInvalid")) {
            return "信息待补充";
        }
        if (s.matches(".*10(0[1-9]|10).*")) {
            return "业务校验未通过";
        }
        if (s.contains("RDMP") || s.contains("需求平台")) {
            return "平台暂时不可用";
        }
        if (s.contains("模型") || s.contains("Model") || s.contains("model")) {
            return "模型服务不可用";
        }
        if (s.contains("拦截") || s.contains("守门")) {
            return "内容被安全拦截";
        }
        return "本次操作未完成";
    }

    /** 系统生成字段的告知。 */    public static String generated(String field, String value) {
        return "已帮你生成" + fieldLabel(field) + "：" + value + "（如不合适可以修改）。";
    }

    /** 写操作未执行的统一说明。 */
    public static String notExecuted() {
        return "本次未执行任何写入。";
    }

    /** 待确认字段清单，最多 3 项（spec 要求单次追问不超过 3 个）。 */
    public static String pending(List<String> fields) {
        if (fields == null || fields.isEmpty()) {
            return "";
        }
        List<String> labels = fields.stream().limit(3).map(UserFacingText::fieldLabel).toList();
        return String.join("、", labels);
    }

    private static String classify(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            return "本次操作未能完成，请稍后重试。";
        }
        // 必须排在「模型」分支之前：截断原因的键里带 Model，否则会被误判成「模型服务不可用」
        if (isOutputIncomplete(s)) {
            return "这次的回答因长度限制没能完整生成。可以把要求拆小一些（例如一次只让我办一件事），"
                    + "或先告诉我要看哪一部分；本次没有改动任何数据。";
        }
        if (s.contains("ToolNotAllowed")) {
            return "这项操作会修改数据，需要先授权。请在输入框下方勾选对应操作后再试；" + notExecuted();
        }
        if (s.contains("ToolCallInvalid")) {
            return "我没能完全理解这项操作需要的信息，请补充或确认后再试；" + notExecuted();
        }
        if (s.contains("1004")) {
            return "这个编码已经被使用了，请换一个，或让我帮你重新生成。";
        }
        if (s.contains("1005")) {
            return "这条数据刚刚被别人更新过，请刷新后再试。";
        }
        if (s.contains("1006")) {
            return "提交的信息不完整或格式不正确，请补充后再试。";
        }
        if (s.contains("1007")) {
            return "这条需求已关闭，不能再修改。";
        }
        if (s.contains("1008")) {
            return "当前操作人不是这条需求的审批人，无法执行审批。";
        }
        if (s.contains("1001")) {
            return "要操作的数据不存在，可能已被删除，请刷新后再试。";
        }
        if (s.contains("1009")) {
            return "该字典项已被业务数据引用，不能删除。";
        }
        if (s.contains("1010")) {
            return "同类型下已存在相同编码的字典项，请换一个编码。";
        }
        if (s.contains("RDMP") || s.contains("需求平台")) {
            return "需求平台暂时不可用，请稍后重试；" + notExecuted();
        }
        if (s.contains("模型") || s.contains("Model") || s.contains("model")) {
            return "助手暂时无法连接模型服务，请稍后重试。";
        }
        if (s.contains("拦截") || s.contains("守门")) {
            return "输入中包含疑似密钥或敏感凭据，为保护数据安全已在出网前拦截。请删除相关内容后重试。";
        }
        return "本次没能完成，原因暂未归类。可以把请求拆小一些或换成更具体的说法重试，并把追踪号发给我们排查。";
    }

    /** 输出不完整（截断/空内容）：与「模型通道不可用」区分开，两者对用户意味着不同的下一步。 */
    private static boolean isOutputIncomplete(String reason) {
        return reason.contains("截断") || reason.contains("Truncated") || reason.contains("空回答")
                || reason.contains("ModelOutputIncomplete");
    }
}
