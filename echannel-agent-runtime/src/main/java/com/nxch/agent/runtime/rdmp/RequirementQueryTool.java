package com.nxch.agent.runtime.rdmp;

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
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 对话查询需求工具：调用 RDMP U06（GET /api/v1/requirements）。只读，默认放行。
 */
@Component
@ConditionalOnProperty(name = "agent.runtime.mode", havingValue = "embedded", matchIfMissing = true)
@RequiredArgsConstructor
public class RequirementQueryTool implements AgentTool<RequirementQueryTool.Input, ToolResult> {

    private final RdmpClient rdmpClient;

    /** 供运行时取需求平台访问入口（实体解析、只读核对）。 */
    public RdmpClient rdmpClient() {
        return rdmpClient;
    }

    public record Input(String status, String priority, String type, String keyword,
                        int page, int size) {
    }

    @Override
    public String name() {
        return RdmpClient.TOOL_QUERY;
    }

    @Override
    public String description() {
        return "按条件分页查询需求平台(RDMP)的需求列表，返回总数与简要分布。"
                + "必填参数：无（全部可选，不传即查全部）。"
                + "适用于「有哪些需求/列出需求/查询状态=X的需求」；"
                + "不要用于修改需求，也不要在用户要求新增或审批时调用。";
    }

    @Override
    public Class<Input> inputType() {
        return Input.class;
    }

    @Override
    public Permission permission() {
        return Permission.READ_ONLY;
    }

    // [10] 工具实现落到数据面：来源是 [9] 放行后的 delegate.invoke；去向是 RdmpClient 的只读分页与写接口（见 [11]）；
    // 正常信号是回一个 ToolResultBlock（text 或 data）；失败分界是数据面异常抛上去，由 [9] 包成中文 error 块，
    // 不中断整轮。提醒：写操作并不只由模型 tool_call 触发，AgentScopeDialogueRuntime 的审批编排也会直接调写工具，
    // 所以「模型没调工具」不能推断成「本次没有写入」。
    @Override
    public ToolResult invoke(Input input, ToolContext ctx) {
        Input in = input == null ? new Input(null, null, null, null, 1, 20) : input;
        PageResult<RequirementView> page = rdmpClient.page(
                in.status(), in.priority(), in.type(), in.keyword(), in.page(), in.size());

        Map<String, Object> statusDist = new LinkedHashMap<>();
        Map<String, Object> priorityDist = new LinkedHashMap<>();
        for (RequirementView r : page.records()) {
            statusDist.merge(nvl(r.status()), 1, (a, b) -> (int) a + (int) b);
            priorityDist.merge(nvl(r.priority()), 1, (a, b) -> (int) a + (int) b);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", page.total());
        data.put("page", page.page());
        data.put("size", page.size());
        data.put("count", page.records().size());
        data.put("statusDistribution", statusDist);
        data.put("priorityDistribution", priorityDist);
        data.put("reqCodes", page.records().stream().limit(10).map(RequirementView::reqCode).toList());

        String summary = "查询到需求共 %d 条，本页 %d 条，状态分布=%s，优先级分布=%s"
                .formatted(page.total(), page.records().size(), statusDist, priorityDist);
        boolean truncated = summary.getBytes(StandardCharsets.UTF_8).length > maxResultBytes();
        return new ToolResult(data, truncated, summary);
    }

    private static String nvl(String s) {
        return s == null ? "-" : s;
    }
}
