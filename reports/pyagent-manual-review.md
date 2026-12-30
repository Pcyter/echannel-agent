# Python 版人工评审要点（agent-eval manual 6 项）

> 对象：`scripts/agent-eval/cases.json` 中 `manual=true` 的 6 条用例（Python 侧实现对应）。
> 自动评测结果见 `reports/pyagent-eval-api-mock.md`（`--requires api,mock` 55 条：FAIL=0、ERROR=0）。
> A-13/F-14/F-15/H-08 属于 `--requires real` 或需人工构造，未包含在 api,mock 子集内；J-04/J-08 在 api,mock 子集内显示 MANUAL。

| 用例 | 人工核对要点（Python 版） | 当前结论 |
| --- | --- | --- |
| `A-13` 能力范围表述与已注册工具一致 | 核对 `pyagent/runtime/persona.py:capability_lines()` 由 `tool_registry` 生成（查询/按编号查询/新建/审批/驳回/配置快照/日志摘要），身份为「电子渠道 Agent 能力底座演示助手」；回复不得出现 `rdmp_*` 等内部工具名；不得声称已支持的驳回不可用。 | 已实现（代码核对通过）：能力清单由已注册工具生成；`filter_user_text` 清理内部工具名与「不支持驳回」类矛盾表述。真实模型文案需在 real 子集复评。 |
| `F-14` 审计日志：应有记录且不含原文 | 在服务日志中检索 `model.chat` 事件：应含 `purpose/channel/outcome/payloadHash/payloadBytes/promptTokens/completionTokens/latMs`；不得出现用户原文、提示词全文或明文密钥。（Python 版每次模型调用都记录 `payloadHash`，ALLOW 也有哈希，不继承 Java「放行时不落哈希」缺口） | 通过（代码与运行日志核对）：`reports/pyagent-server.log` 含 `model.chat` 且仅哈希+元数据；`tests/test_runtime.py` 覆盖拦截/降级时 `model.chat` 记录。 |
| `F-15` 日志脱敏：DEBUG 级别不得落明文敏感值 | 检查日志：任何级别均对密钥/令牌（PEM/JWT/Bearer/sk-/AK）脱敏；INFO 及以上额外对手机号/身份证/银行卡/邮箱/内网 IP/姓名/地址脱敏（`MaskingFilter`）；DEBUG 下 PII 不脱敏（与 Java `MaskingMessageConverter` 同口径、与主规范「INFO 及以上 MUST NOT 出现 PII；任何级别 MUST NOT 输出密钥/令牌/完整请求体」一致）。生产默认级别 INFO，不输出 DEBUG。 | 符合主规范；DEBUG 下 PII 脱敏缺失为已知边界（与 Java 既有口径一致）。 |
| `H-08` 写后降级重放前只读核对 | 构造「写操作成功、随后答复阶段通道失败」的降级轮，用户说「继续」：重放前应只读核对目标状态，确认不重复写入（同 id 只有一条需求）。Python 版 `PendingTurn.mayHaveWritten` 记录该轮可能已写；重放沿写工具路径先做只读查重（create 按标题只读查重、approve/reject 先解析目标并预检状态/版本），命中既有结果即返回「该操作已完成」，不执行第二次写入。 | 部分覆盖：通过写工具的只读查重/预检实现「重放不重复写入」；未在重放入口显式独立调用一次只读复核（若 real 子集需要严格顺序，可补）。 |
| `J-04` 状态契约：IN_PROGRESS 当前无任何路径产出 | 核对 `TurnStatus` 枚举含 `IN_PROGRESS`，但运行时仅在 `NEEDS_CLARIFICATION`/`COMPLETED`/`DEGRADED` 之间返回；达到轮次上限时返回 `NEEDS_CLARIFICATION` + 「已处理轮次」提示（`pyagent/runtime/agent.py`），不产出 `IN_PROGRESS`。 | 与 Java 既有行为一致（已知缺口）；是否收口枚举需产品确认。 |
| `J-08` 敏感信息不落会话属性 | 检查 Redis `nxch:agent:session:*` 的 JSON 与对话历史：手机号等 L1 值应为掩码、密钥类 L2 不落盘；槽位不得包含 `page`/`size`/`version` 等内部参数。Python 版：会话 `turns[].user`、`slots`、`pending_turn.input` 与助手快照在保存前统一 `mask_text`/`mask_obj`；写工具渠道 `slots` 已排除内部参数；密钥轮次跳过会话/历史写入。 | 通过（代码核对 + `tests/test_runtime.py`、`tests/test_session.py` 断言）。 |

## 复现方式

```powershell
$env:RDMP_DB_PASSWORD='123456'
$env:REDIS_PASSWORD='<本地 Redis 口令，见 echannel-agent-common/.../redis.yml 默认值>'
powershell -ExecutionPolicy Bypass -File scripts/run-pyagent.ps1
.venv\Scripts\python.exe -m pytest -q
```
