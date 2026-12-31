package com.nxch.agent.runtime.rdmp;

import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.runtime.dto.RdmpDtos.CreateRequirementRequest;
import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementView;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolResult;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 对话新增需求工具：调用 RDMP U05（POST /api/v1/requirements）。
 * 写操作，需会话 allowedTools 显式授权；reporter 由 X-User-Id 透传。
 */
@Component
@ConditionalOnProperty(name = "agent.runtime.mode", havingValue = "embedded", matchIfMissing = true)
@RequiredArgsConstructor
public class RequirementCreateTool implements AgentTool<RequirementCreateTool.Input, ToolResult> {

    /** 会话内写意图窗口（D1）：同会话同标题 10 分钟内视为同一意图，避免误伤历史同名需求。 */
    private static final long INTENT_WINDOW_SECONDS = 10 * 60;

    private final RdmpClient rdmpClient;
    /** 会话内已创建的意图结果缓存（key = userId|sessionId|规范化标题）。 */
    private final ConcurrentHashMap<String, IntentEntry> createdIntents = new ConcurrentHashMap<>();

    private record IntentEntry(RequirementView view, Instant expiresAt) {
        boolean valid() {
            return Instant.now().isBefore(expiresAt);
        }
    }

    public record Input(
            String title,
            String description,
            String type,
            String priority,
            String owner,
            String reviewer,
            String expectDate) {
    }

    @Override
    public String name() {
        return RdmpClient.TOOL_CREATE;
    }

    @Override
    public String description() {
        return "在需求平台(RDMP)新建一个需求，返回编号(reqCode)与状态(DRAFT)。"
                + "必填参数：title（需求名称）；description（需求描述）可选，用户表示「描述你来写」时请根据标题生成一句话描述直接传入，不要向用户追问描述；reviewer 不填时默认指定为当前操作人，便于后续审批。"
                + "仅在用户明确要求新增/创建需求时调用；"
                + "不要用于修改已有需求，也不要在用户只是查询时调用。";
    }

    @Override
    public Class<Input> inputType() {
        return Input.class;
    }

    @Override
    public Permission permission() {
        return Permission.WRITE;
    }

    @Override
    public ToolResult invoke(Input input, ToolContext ctx) {
        if (input == null || input.title() == null || input.title().isBlank()) {
            throw new ToolException(name(), "title 必填");
        }
        // 仅标题为必填；「描述你来写」时若模型未给出描述，以标题兜底生成，避免因可选描述反复追问
        String description = input.description();
        if (description == null || description.isBlank()) {
            description = input.title().trim();
        }
        // IDEM-01：写前查重（会话内近期窗口）。同义改写（标题规范化后同键）已创建等价需求时，返回既有结果，不再写入第二条。
        String intentScope = intentScope(ctx, normalizeTitle(input.title()));
        ToolResult duplicate = duplicateCheck(input, intentScope, ctx);
        if (duplicate != null) {
            return duplicate;
        }
        // 审批人兜底：对话侧只有一个操作人身份，不显式指定 reviewer 时，
        // RDMP 的「空审批人禁止自审」会让这条需求永远批不动（code=1008）。
        // 这里默认把审批人指定为当前操作人，后续「帮我通过」才走得通。
        String reviewer = input.reviewer();
        if (reviewer == null || reviewer.isBlank()) {
            reviewer = ctx.userId();
        }
        CreateRequirementRequest body = new CreateRequirementRequest(
                input.title().trim(), description,
                input.type(), input.priority(), input.owner(), reviewer,
                parseDate(input.expectDate()));
        RequirementView view = rdmpClient.create(body, ctx.userId());
        rememberIntent(intentScope, view);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", view.id());
        data.put("reqCode", view.reqCode());
        data.put("status", view.status());
        data.put("version", view.version());
        data.put("reporter", view.reporter());
        data.put("reviewer", view.reviewer());

        String summary = "已新增需求 %s（id=%d，status=%s，reporter=%s，reviewer=%s）"
                .formatted(view.reqCode(), view.id(), view.status(), view.reporter(), view.reviewer());
        boolean truncated = summary.getBytes(StandardCharsets.UTF_8).length > maxResultBytes();
        return new ToolResult(data, truncated, summary);
    }

    static LocalDate parseDate(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(s.trim());
        } catch (RuntimeException e) {
            throw new ToolException("rdmp_date", "日期格式应为 yyyy-MM-dd: " + s);
        }
    }

    /** 标题规范化（IDEM 查重键）：全半角统一、去空白与尾部标点、小写，防止"登录失败重试 "与"登录失败重试"绕过查重。 */
    static String normalizeTitle(String title) {
        if (title == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(title.length());
        for (char c : title.toCharArray()) {
            // 全角字符 0xFF01-0xFF5E 减 0xFEE0 转半角；全角空格 0x3000 视为普通空白
            if (c >= '\uFF01' && c <= '\uFF5E') {
                sb.append((char) (c - 0xFEE0));
            } else {
                sb.append(c);
            }
        }
        String t = sb.toString().trim()
                .replaceAll("[\\s\\u3000]+", "")
                .replaceAll("[。．.！!？?，,、~～…\\-]+$", "");
        return t.toLowerCase();
    }

    /** 会话内意图键：不同用户/不同会话互不影响，规范化标题保证同义改写同键。 */
    private static String intentScope(ToolContext ctx, String norm) {
        String user = ctx == null || ctx.userId() == null ? "" : ctx.userId();
        String session = ctx == null || ctx.sessionId() == null ? "" : ctx.sessionId();
        return user + "|" + session + "|" + norm;
    }

    private void rememberIntent(String scope, RequirementView view) {
        if (view == null || scope == null) {
            return;
        }
        createdIntents.put(scope, new IntentEntry(view,
                Instant.now().plusSeconds(INTENT_WINDOW_SECONDS)));
    }

    /**
     * 写前查重（IDEM-01 / D1）：只在同一会话、同一用户、近期窗口内命中时返回既有结果；
     * 历史存量同名需求不参与去重，避免误伤不同批次真实新建。查重仅用只读查询（U06 keyword）。
     */
    private ToolResult duplicateCheck(Input input, String scope, ToolContext ctx) {
        String norm = normalizeTitle(input.title());
        if (norm.isBlank()) {
            return null;
        }
        IntentEntry local = createdIntents.get(scope);
        if (local != null) {
            if (local.valid()) {
                return duplicateResult(local.view());
            }
            createdIntents.remove(scope, local);
        }
        // keyword 走上游标题模糊匹配，用规范化后的标题作关键词可命中同义改写
        PageResult<RequirementView> page =
                rdmpClient.page(null, null, null, norm, null, 1, 20);
        if (page == null || page.records() == null || page.records().isEmpty()) {
            return null;
        }
        Instant floor = Instant.now().minusSeconds(INTENT_WINDOW_SECONDS);
        String user = ctx == null ? null : ctx.userId();
        for (RequirementView view : page.records()) {
            if (view == null || !norm.equals(normalizeTitle(view.title()))) {
                continue;
            }
            Instant created = parseCreatedAt(view.createdAt());
            if (created == null || created.isBefore(floor)) {
                continue;
            }
            if (user != null && !user.isBlank()
                    && view.reporter() != null && !user.equals(view.reporter())) {
                continue;
            }
            rememberIntent(scope, view);
            return duplicateResult(view);
        }
        return null;
    }

    private static Instant parseCreatedAt(LocalDateTime raw) {
        if (raw == null) {
            return null;
        }
        return raw.atZone(ZoneId.systemDefault()).toInstant();
    }

    private static ToolResult duplicateResult(RequirementView view) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", view.id());
        data.put("reqCode", view.reqCode());
        data.put("status", view.status());
        data.put("version", view.version());
        data.put("duplicate", true);
        String summary = "该需求已存在（%s，id=%d，status=%s），本次未重复创建。"
                .formatted(view.reqCode(), view.id(), view.status());
        return new ToolResult(data, false, summary);
    }
}
