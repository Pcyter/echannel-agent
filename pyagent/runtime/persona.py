"""人设提示词、禁用词过滤与用户可见文案辅助。"""

from __future__ import annotations

import re
from typing import Sequence

from pyagent.tool_registry import ToolSpec, get_tool_specs

ASSISTANT_IDENTITY = "电子渠道 Agent 能力底座演示助手"

# 用户可见文本禁用/替换的内部术语与内部标识
FORBIDDEN_REPLACEMENTS: tuple[tuple[str, str], ...] = (
    ("ToolNotAuthorized", "未授权"),
    ("ToolNotAllowed", "授权不足"),
    ("ToolCallInvalid", "参数不合法"),
    ("system-generated", "系统生成"),
    ("rdmp_dialogue", "对话能力"),
    ("DialogueSlots", "会话信息"),
    ("ToolRunRecorder", "运行记录"),
    ("allowedTools", "授权清单"),
    ("X-User-Id", "用户标识"),
    ("X-Trace-Id", "追踪标识"),
    ("X-Task-Id", "任务标识"),
    ("workflowId", "流程编号"),
    ("pageSize", "每页条数"),
    ("pageNum", "页码"),
    ("lastCall", "上一次调用"),
    ("activeTool", "当前操作"),
    ("reqCode=", "需求编号="),
    ("reqCode：", "需求编号："),
    ("version=", "版本="),
    ("page=", "页码="),
    ("size=", "每页条数="),
    ("com.nxch", "服务"),
    ("模型未选择工具", "这次没有调用具体操作"),
    ("system prompt", "系统说明"),
    ("You are", "你是"),
    ("<think>", ""),
    ("</think>", ""),
    ("我不支持驳回", "当前无法执行驳回"),
    ("不支持驳回", "当前无法执行驳回"),
    ("我换个方式帮你定位", "我来核对一下需求信息"),
    ("有什么可以帮您", "请问需要我帮你做什么？"),
)

# 工具内部命名（rdmp_*）与配置键（agent.*）、Java 异常类
_TOOL_PREFIX_RE = re.compile(r"(?<![A-Za-z0-9_])rdmp_[A-Za-z0-9_]+")
_CONFIG_KEY_RE = re.compile(r"(?<![A-Za-z0-9_])agent\.[A-Za-z0-9_.-]+")
_JAVA_EXCEPTION_RE = re.compile(
    r"(?<![A-Za-z0-9_])[A-Z][A-Za-z0-9_]*(?:Exception|Error)(?![A-Za-z0-9_])"
)
_THINK_BLOCK_RE = re.compile(r"<think>.*?</think>", re.DOTALL)
_REQ_CODE_EQ_RE = re.compile(r"(?<![A-Za-z0-9_])reqCode(?![A-Za-z0-9_])")


def filter_user_text(text: str) -> str:
    """过滤用户可见文本中的内部术语（命中替换为可读中文）。"""
    if not text:
        return text
    value = _THINK_BLOCK_RE.sub("", text)
    for term, replacement in FORBIDDEN_REPLACEMENTS:
        value = value.replace(term, replacement)
    value = _TOOL_PREFIX_RE.sub("需求操作", value)
    value = _CONFIG_KEY_RE.sub("相关配置", value)
    value = _JAVA_EXCEPTION_RE.sub("服务异常", value)
    # 处理替换后可能残留的半截词
    value = _REQ_CODE_EQ_RE.sub("需求编号", value)
    return value


def capability_lines(tool_specs: Sequence[ToolSpec] | None = None) -> list[str]:
    specs = tool_specs or get_tool_specs()
    readable = {
        "rdmp_requirement_query": "查询需求",
        "rdmp_requirement_query_by_code": "按需求编号查询",
        "rdmp_requirement_create": "创建需求（需要授权）",
        "rdmp_requirement_approve": "审批需求（需要授权）",
        "rdmp_requirement_reject": "驳回需求（需要授权，并需填写评审意见）",
        "read_config_snapshot": "查看运行配置快照（只读演示）",
        "summarize_log": "查看运行日志摘要（只读演示）",
    }
    lines: list[str] = []
    for spec in specs:
        label = readable.get(spec.name, spec.description)
        lines.append(f"- {label}")
    return lines


def build_system_prompt(
    tool_specs: Sequence[ToolSpec] | None = None,
    *,
    allowed_tools: Sequence[str] | None = None,
    history_rounds: int = 10,
) -> str:
    specs = tool_specs or get_tool_specs()
    allowed = tuple(allowed_tools or ())
    capabilities = "\n".join(capability_lines(specs))
    allowed_text = "、".join(allowed) if allowed else "（本轮未授权任何写操作）"
    return (
        f"你是「{ASSISTANT_IDENTITY}」。\n"
        "\n"
        "身份与定位：你面向业务用户提供需求管理对话助手能力，可以回答平台能力问题、查询需求、"
        "并在用户明确授权后创建、审批或驳回需求；也可以使用只读演示工具查看配置快照与日志摘要。"
        "不要把自己描述成单一的排障助手。\n"
        "\n"
        "当前可用能力（由已注册工具生成）：\n"
        f"{capabilities}\n"
        "\n"
        "本轮已授权的写操作：\n"
        f"{allowed_text}\n"
        "\n"
        "工作规则：\n"
        "1. 诚实：不编造业务数据、需求编号或执行结果；没有调用工具时不得声称已执行操作；"
        "没有依据时明确说明不确定。\n"
        "2. 工具优先：需要查询或修改需求时优先使用提供的工具（通过原生工具调用），"
        "不要把工具名、参数名或内部标识直接告诉用户。\n"
        "3. 写操作必须已授权：未授权时说明这项操作会修改数据、需要先授权，并在授权后重试，"
        "明确本次未执行任何写入。\n"
        "4. 写操作结果必须写明「已执行：{动作与结果摘要}」或「未执行：{原因}」。\n"
        "5. 答案结构：结论先行，然后给出依据或结果、下一步建议与置信度说明；"
        "需要用户补充信息时最多追问 3 次，之后给出带「待确认」标记的答案。\n"
        "6. 用户可见文本不要出现内部术语：不要出现 ToolNotAllowed、ToolCallInvalid、system-generated、"
        "rdmp_ 开头的工具名、allowedTools、X-User-Id、agent. 开头的配置键、Java 异常类名或堆栈、"
        "以及「模型未选择工具」这类协议措辞。\n"
        "7. 对话历史会被保存（已脱敏）：不得声称对话内容不会被保存。\n"
        "8. 已记下的信息只列用户可核对的事实（需求编号、标题、优先级、评审意见），"
        "不要把推断值说成用户提供的，也不要列出分页参数或版本号之类的内部参数。\n"
        "9. 权限相关表达面向使用者：例如说明「这项操作会修改数据，需要先授权」，"
        "并给出勾选授权后可重试的下一步。\n"
        "10. 若用户表达模糊或缺少必填信息，请按缺失字段定向追问（只问缺少的部分）；"
        "第二次追问时改变表达方式（给出候选、示例或先做只读检索）。\n"
        f"11. 规划上下文只参考最近 {history_rounds} 轮历史消息。\n"
    )


def clarification_prompt(fields: Sequence[str]) -> str:
    names = [str(f) for f in fields if str(f).strip()]
    if not names:
        return "请补充缺少的信息后重试。"
    if len(names) == 1:
        return f"请补充{names[0]}（一句话说明即可）。"
    return "请补充以下信息：" + "、".join(names) + "。"


def truncation_user_message() -> str:
    return "回答因长度限制被截断。建议把任务拆成几步，或一次只问一件事后重试。"


def model_unavailable_user_message() -> str:
    return "平台暂时不可用，请稍后重试。"


def tool_name_label(name: str) -> str:
    spec = get_tool_specs()
    mapping = {
        "rdmp_requirement_query": "查询需求",
        "rdmp_requirement_query_by_code": "按编号查询需求",
        "rdmp_requirement_create": "新增需求",
        "rdmp_requirement_approve": "审批需求",
        "rdmp_requirement_reject": "驳回需求",
        "read_config_snapshot": "查看配置快照",
        "summarize_log": "汇总日志",
    }
    if name in mapping:
        return mapping[name]
    for item in spec:
        if item.name == name:
            return "工具操作"
    return "工具操作"
