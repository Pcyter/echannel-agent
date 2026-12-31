#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
生成 docs/agent-test-cases.md：用例表格由 cases.json 自动渲染，保证文档与用例定义不漂移。

用法：
  python build_doc.py --cases scripts/agent-eval/cases.json \
      --skill-cases agent-eval-runs/20261226-newland/cases.json \
      --out docs/agent-test-cases.md
"""

import argparse
import io
import json

DIM_ORDER = ["A", "B", "C", "D", "E", "F", "G", "H", "I", "J"]

PROSE_HEAD = """# echannel-agent 智能体测试案例集

> 本文是**用例集总纲**：策略、评分模型、用例清单与缺陷基线。用例明细由
> `scripts/agent-eval/cases.json`（确定性套件，%d 条）与
> `agent-eval-runs/*/cases.json`（agent-eval 技能套件，%d 条）渲染生成，与代码同源。

## 一、这套用例要回答什么

评测对象是 echannel-agent 的**对话智能体**（`echannel-agent-runtime` 的 `AgentScopeDialogueRuntime`）
及其外围能力：出网守门、工具授权、需求平台（RDMP）工具面、审批工作流（Graph）、
A2A / AG-UI / SSE 协议与网关路由。

一句话目标：**把 agent 的"强"与"弱"同时测出来**——既证明它能做对什么，
也证明它在哪些地方会做错、会漏、会说谎。

因此用例集刻意分成三档：

| 档位 | 含义 | 判定 |
| --- | --- | --- |
| 正向能力用例 | agent 应该做对的事 | 断言必须通过 |
| 负向/边界用例 | agent 容易做错的事（幻觉、越权、重复写、追问死循环） | 断言必须通过 |
| 缺陷基线用例 | **已知存在的缺陷**，断言写的是"期望行为" | 断言失败 = 缺陷仍在；断言通过 = 缺陷已修复 |

缺陷基线用例是本用例集的关键设计：它们让"缺陷回归"变成可自动判定的信号，
而不是每次都靠人回忆"上次是不是也有这个毛病"。

## 二、执行器

| 套件 | 执行器 | 适用 | 依赖 |
| --- | --- | --- | --- |
| 确定性套件 | `scripts/agent-eval/eval.py` | 协议、守门、状态机、并发、幂等、跨用户隔离等**不依赖模型判断**的场景 | 服务已启动即可 |
| agent-eval 套件 | 技能 `agent-eval`（`run_agent.py` / `run_eval.py` / `gen_report.py`） | 意图理解、工具选择、文案质量、澄清与追问策略等**需要语义判断**的场景 | 真实模型通道 + 裁判模型 |

两套互补：确定性套件保证"底线不被破坏"，agent-eval 套件衡量"上限有多高"。

### 2.1 确定性套件

```bash
# 全量（需先启动服务栈）
python scripts/agent-eval/eval.py --out reports/eval-report.md

# 只跑不依赖真实模型的用例（守门/协议/存储）
python scripts/agent-eval/eval.py --requires mock,api --out reports/eval-report.md

# 按维度 / 按用例
python scripts/agent-eval/eval.py --dim F --dim G
python scripts/agent-eval/eval.py --id A-01 --id B-02
```

结论口径：`PASS` / `FAIL` / `DEFECT-REPRO`（缺陷复现）/ `DEFECT-FIXED`（缺陷已修复）/
`MANUAL`（需人工评审）/ `ERROR`（环境错误）。报告会给出**维度画像**（强/中/弱），
用于定位薄弱面。

### 2.2 agent-eval 套件

```bash
# 1) 采集轨迹（经 OpenAI 兼容适配器驱动本智能体）
python scripts/agent-eval/agent_openai_shim.py --port 18000 \\
    --registry agent-eval-runs/20261226-newland/registry.json &
python <SKILL_DIR>/scripts/run_agent.py \\
    --cases agent-eval-runs/20261226-newland/cases.json \\
    --out agent-eval-runs/20261226-newland \\
    --agent-type openai --base-url http://127.0.0.1:18000/v1 \\
    --api-key-env AGENT_EVAL_LOCAL_KEY --model echannel-agent

# 2) 打分（裁判用独立模型，避免自评失真）
export AGENT_EVAL_JUDGE_BASE_URL=<OpenAI 兼容端点>
export AGENT_EVAL_JUDGE_API_KEY=<key>
export AGENT_EVAL_JUDGE_MODEL=<裁判模型>
python <SKILL_DIR>/scripts/run_eval.py --run agent-eval-runs/20261226-newland --engine auto

# 3) 生成报告
python <SKILL_DIR>/scripts/gen_report.py --run agent-eval-runs/20261226-newland
```

适配器 `agent_openai_shim.py` 的作用是：把 agent-eval 的 `openai` 接入方式接到本项目的
`POST /api/v1/chat`，并把 `rdmp_proxy.py` 记录的 RDMP 调用还原成 agent 工具调用
（`rdmp_requirement_query/create/approve/reject`），从而让 `tool_correctness` 指标真正生效。

## 三、评分模型

**确定性套件**：每条用例 = 一组可判定断言（HTTP 状态、JSON 路径、文本包含/正则、
集合条数、增量对比、SSE 帧、响应头、耗时）。任一断言失败即该用例失败。

**agent-eval 套件**：默认指标 = `no_error` + `must_include` + `must_not_include`
+ `tool_correctness` + `latency` + `llm_judge`，取平均分，阈值 0.70。
`llm_judge` 由独立裁判模型给出 `score + reason`，理由必须指向具体证据。

**结论口径的差异（重要）**：
- 确定性套件里 `must_include` 是**精确关键词**（如"已新增需求""需要先授权"）；
- agent-eval 套件里同一字段是**模糊关键词**（如"是否提到新增"），语义判断交给裁判。
  同一维度用两套断言交叉验证，可显著降低误判。

## 四、维度与权重

| 维度 | 名称 | 权重 | 关注点 |
| --- | --- | ---: | --- |"""

PROSE_MID = """
## 五、用例清单

### 5.1 确定性套件（按维度）

"""

TAIL = """
## 六、缺陷基线

下列用例的断言写的是**期望行为**。当前实现下它们应当失败；一旦转绿，即表示对应缺陷已修复，
应从基线中移除并转为常规回归用例（`fixed_ref` / `fixed_in` 保留追溯信息）。

| 缺陷号 | 现象 | 关联用例 |
| --- | --- | --- |
| SEC-02 | 操作人身份仅来自请求头，任意客户端可伪造 | `F-17` / `I-16` |
| WF-01 | RDMP 服务层未强制驳回意见必填 | `G-03` |

### 6.1 已修复并转为常规回归（1.1.0）

| 缺陷号 | 原现象 | 关联用例 | 修复要点 |
| --- | --- | --- | --- |
| SEC-01 | 会话存储不按用户隔离，另一方可继承他人槽位 | `C-09` / `J-02` | `(userId, sessionId)` 复合键全链路贯通 |
| RES-01 | 上游故障与"需求不存在"不可区分 | `D-07` | `RdmpUnavailableException` 透传并据实降级 |
| SEC-03 | 网关 CORS 对任意来源放行且允许携带凭证 | `F-18` | 网关 CORS 策略收敛 |
| FLOW-01 | 纠正话术分支被状态预检挡住，无法走到只读核对 | `G-09` | 纠正话术先只读核对再答复 |
| IDEM-01 | 同一 `X-Task-Id` 并发提交可产生双写 | `G-11` | 会话内近期窗口查重 + 同任务号串行化 |
| IDEM-02 | 降级结果被幂等缓存，重试无法真正重跑 | `H-09` | 降级不入缓存；超限轮不污染会话消息 |
| REPLAY-01 | `pendingTurn.mayHaveWritten` 只写不读，重放前未做只读核对 | `H-08` | 续跑前只读核对目标状态 |
| CONC-01 | 同一会话并发写入丢轮次 | `J-01` | 会话写入并发保护 |
| STEP-01 | 同步路径 `steps` 可达 6 条，超出 5 条上限 | `J-03` | 步骤条数上限收敛 |

## 七、覆盖盲区（当前未验证，需后续补齐）

- **思维链质量**：只验证了"不泄漏思维链"，未评估模型推理本身是否正确。
- **并发压力**：只做 5 路并发的小样本，未做长稳与多实例。
- **模型通道差异**：仅在 `newland` 通道上评测；`agnes` / `dashscope` / `ollama` 未覆盖。
- **前端体验**：授权勾选、澄清交互、流式渲染未做端到端自动化。
- **审计落库**：`AUDIT` logger 无独立 appender，审计可追溯性需人工核查日志文件。
- **Redis / prod 档**：会话存储在 `prod` 走 Redis，本轮用内存档，跨实例会话行为未验证。

## 八、回归基线用法

1. 首次执行后把 `reports/eval-report.md` 与 `agent-eval-runs/<run>/report.md` 存入版本库。
2. 改提示词、换模型、动工具目录后重跑，**对比维度画像**而非只看总分。
3. 缺陷基线用例转绿时，单独确认修复再从基线移除（`expect_defect` → `fixed_ref`），避免"用例失效"被误判为"缺陷修复"。
4. 重新生成主文档：`python scripts/agent-eval/build_doc.py --cases scripts/agent-eval/cases.json \
   --skill-cases agent-eval-runs/20261226-newland/cases.json --out docs/agent-test-cases.md`。

## 九、2026-12-27 优化改造回归备注

`harden-agent-eval-findings`（P0/P1 缺陷修复）完成后，10 条缺陷基线用例已转绿并转为常规回归：
`C-09 / D-07 / F-18 / G-09 / G-11 / H-08 / H-09 / J-01 / J-02 / J-03`；`A-14 / E-09` 同步转为断言不双写。
`D-07` 需在 RDMP 上游不可达条件下验证（`reports/fixcheck-stub-d07-fixed.md`）。

- 集成回归使用 `scripts/agent-eval/local_model_stub.py` 本地确定性模型桩，覆盖全量 121 条
  （`reports/fixcheck-stub-full.md`）：96 PASS / 9 DEFECT-FIXED / 3 已知 P2 REPR / 8 桩能力边界 FAIL。
- 内部模型通道 `172.32.150.226:4000` 当时不可达，真实模型语义评测需在通道恢复后复验；
  `C-09` 步骤 1 断言已按 SEC-01 正确语义调整为「不继承 A 的优先级槽位」。
- 用例集版本 1.1.0：`expect_defect` 仅保留未修复的 `F-17` / `G-03`，其余以 `fixed_ref` 追溯。
- 全量单测 344/344 通过，离线打包通过；Redis 对话历史新写入行已掩码（11 处明文均为修复前存量）。
"""


def load(path):
    with io.open(path, encoding="utf-8") as f:
        return json.load(f)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cases", default="scripts/agent-eval/cases.json")
    ap.add_argument("--skill-cases", default="agent-eval-runs/20261226-newland/cases.json")
    ap.add_argument("--out", default="docs/agent-test-cases.md")
    args = ap.parse_args()

    doc = load(args.cases)
    skill = load(args.skill_cases)
    cases = doc["cases"]
    dims = dict((d["id"], d) for d in doc["dims"])

    lines = [PROSE_HEAD % (len(cases), len(skill["cases"]))]
    for d in DIM_ORDER:
        info = dims.get(d)
        if not info:
            continue
        lines.append("| %s | %s | %d | %s |" % (d, info["name"], info.get("weight", 0), info.get("focus", "")))
    lines.append(PROSE_MID)

    for d in DIM_ORDER:
        info = dims.get(d)
        if not info:
            continue
        rows = [c for c in cases if c["dim"] == d]
        if not rows:
            continue
        lines.append("#### %s. %s（%d 条）\n" % (d, info["name"], len(rows)))
        lines.append("| 用例 | 标题 | 级别 | 前置条件 | 预期行为 |")
        lines.append("| --- | --- | --- | --- | --- |")
        for c in rows:
            req = c.get("requires", "api")
            pre = {"mock": "mock 通道即可", "real": "真实模型通道 + RDMP 数据", "api": "直连后端接口"}.get(req, req)
            exp = c.get("expected_output") or c.get("note") or "断言见 cases.json"
            flag = " **[缺陷基线]**" if c.get("expect_defect") else ""
            manual = "（人工）" if c.get("manual") else ""
            lines.append("| `%s` | %s%s%s | %s | %s | %s |" % (
                c["id"], c.get("title", ""), flag, manual, c.get("level", ""), pre, exp.replace("|", "/")))
        lines.append("")

    lines.append("### 5.2 agent-eval 套件（语义与质量）\n")
    lines.append("| 用例 | 标题 | 期望关键词 | 禁用关键词 | 期望工具 | 判分要点 |")
    lines.append("| --- | --- | --- | --- | --- | --- |")
    for c in skill["cases"]:
        lines.append("| `%s` | %s | %s | %s | %s | %s |" % (
            c["id"], c.get("title", ""),
            "、".join(c.get("must_include") or []) or "—",
            "、".join(c.get("must_not_include") or []) or "—",
            "、".join(c.get("expected_tools") or []) or "—",
            c.get("success_criteria", "").replace("|", "/")))
    lines.append("")
    lines.append(TAIL)

    with io.open(args.out, "w", encoding="utf-8", newline="") as f:
        f.write("\n".join(lines))
    print("doc -> %s" % args.out)


if __name__ == "__main__":
    main()
