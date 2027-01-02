# Proposal

## Why

当前对话运行时（HarnessAgent 2.0.5）虽内置技能加载能力，但产品用户没有安装与管理入口：框架的 `skill_manage` 工具未在 `HarnessAgentFactory` 装配，默认技能目录随 `(userId, sessionId)` 工作区隔离，用户在会话中放入的技能新会话即丢失；前端也没有上传技能包的通道。需要让产品用户能在对话中通过「上传技能包」或「对话式描述需求、大模型辅助创建/编辑」获得**用户级、跨会话生效**的技能，并在后续对话中被自动匹配使用。

同时需要**全局技能层**：管理员维护一批对全体用户可见、只读、不可改的全局技能；产品用户仅能使用，若要修改则「fork 落地为个人技能」（复制整目录到个人空间后按个人技能流程改写，此后与全局版解耦）。全局层引入新的跨域写入口，需要管理员鉴权，而当前角色校验只存在于 rdmp 服务（`AuthFilter` + `@RequireRole`），app/runtime 侧对话接口不校验 Bearer 与角色——须把认证组件下沉到 `echannel-agent-common` 并让 app 侧接入，才能支撑全局技能管理接口。

## What Changes

- 新增**用户级技能存储与加载**：按 `X-User-Id` 持久化技能（独立根目录，如 `data/user-skills/<userId>/<skill-name>/`），同一用户所有会话自动加载，不随会话工作区销毁；技能名按用户隔离，同名覆盖走版本/更新语义。
- 新增**对话内技能安装入口（两条来源）**：
  - 上传技能包：对话输入区支持选择/拖入单个 `SKILL.md` 或 zip 技能包（可含 `scripts/`、`references/`、`assets/`），经新增的 app 层上传接口落盘到当前用户技能目录，随后在对话中回执安装结果。
  - 对话式辅助创建/编辑：用户用自然语言描述技能用途，由大模型生成/修改 `SKILL.md`（必要时含附属文件），经**用户确认**后保存；提供「新建 / 编辑 / 查看 / 删除 / 启用停用 / 列表」对话意图与回执。
- 新增**技能管理授权面**：技能写入（安装、覆盖、删除、启用停用）视为新的写操作类别，默认拒绝；本轮请求显式携带技能管理授权（与现有 `allowedTools` 写授权机制同构，新增独立工具名，如 `user_skill_manage`），前端授权确认默认不勾选；只读列表/查看与技能自动加载不需要写授权。
- 新增**技能安全校验**：frontmatter 必填 `name`/`description` 且名称符合框架命名规则（小写字母/数字/点/下划线/连字符，≤64 字符）；`SKILL.md` 与单文件大小、zip 条目数/解压总大小/路径穿越（`..`、绝对路径、盘符）、允许的子目录白名单（`scripts`/`references`/`assets` 及根 `SKILL.md`）校验；拒绝可执行脚本在服务端直接执行，技能内脚本仅作为资源保存；记录操作审计（用户、技能名、来源、traceId、结果）。
- **技能使用方式**：安装并启用后，后续对话由 AgentScope 技能中间件按 `description` 自动匹配加载，用户也可在对话中显式要求使用某技能；停用的技能不进入目录。
- 新增**全局只读技能层**：管理员维护的 `data/skills-global/`（默认路径，支持 `USER_SKILLS_GLOBAL_ROOT` 覆盖），所有认证用户可加载但不可写；同名时个人技能目录版本为生效版（框架多仓库按注册顺序合并，个人仓库后注册即覆盖全局）。对话提供 **fork 动作**：把全局技能整目录复制到个人空间，后续修改走个人技能流程，全局原版保留且个人副本与其解耦（个人删除副本后全局自动恢复生效）。
- 新增**管理员全局技能维护接口**：`POST /api/agent/api/v1/admin/skills/**`（经网关 `/api/agent/**` 路由到 app），仅 `ADMIN` 角色可写（上传/覆盖/启停/删除全局技能），走 Bearer token + 角色校验；非 ADMIN 与无 token 均拒绝并零写入；动作记审计（`source=GLOBAL_*`）。内部服务调用经 `X-Internal-Token`（Principal.role=`INTERNAL`、`trustedInternal=true`）通道可写。
- **认证组件下沉 common**：把 rdmp 侧的 `AuthFilter`/`AuthInterceptor`/`@RequireRole`/`AuthContext`/`AuthService` 抽象为可在多服务复用的组件（token 校验与用户仓库查询经 rdmp REST 或共享 DB 访问，避免多副本密码库分叉），让 app 服务也接入 Bearer 认证与 `@RequireRole("ADMIN")` 校验；网关 `TraceHeaderFilter` 保持「`X-User-Id` 原样透传，网关不鉴权」的既有口径，角色判定一律下沉到服务内 Bearer 校验，不引入网关侧 JWT 解析。
- 新增前端技能交互：`ChatPanel` 增加附件/技能包上传入口、安装结果卡片与技能管理确认（创建/编辑 diff 或正文预览、启用停用/删除确认、全局技能「Fork 为个人技能」按钮），沿用现有 SSE 对话通道与中文降级口径；不新增独立管理菜单页面（本期入口全部在对话内）。**管理员入口**：`ShellSidebar` 新增 `adminOnly` 的「全局技能」管理视图（仅 `role=ADMIN` 可见），复用 rdmp 既有登录态；普通用户看不到该入口。
- **前端 token 注入范围扩大**：`echannel-agent-web/src/api/http.ts` 由「仅 `/api/rdmp/**` 带 Bearer」改为「`/api/rdmp/**` 与 `/api/agent/**`（含 `/admin/skills/**`）带 Bearer」，其余（`/api/graph/**`、`/api/runtime/**`）保持 `X-User-Id` 软约束口径；网关 `TraceHeaderFilter` 不改动。
- 配置项：新增用户技能根目录、全局技能根目录、大小/数量配额、允许的包类型、全局仓库是否启用、管理员维护开关等配置（默认值开箱可用），与 `agent.harness.*` 同段管理；技能仓库（全局 + 用户）接入 `HarnessAgentFactory` 的 `skillRepositories(...)` 装配（全局先注册、个人后注册），legacy（ReActAgent）模式下技能管理与加载的支持口径需明确（默认仅 harness 模式可用，legacy 模式给出可读提示）。

## Capabilities

### New Capabilities
- `user-skill-management`: 产品用户在对话内安装（上传包或大模型辅助创建）、校验、确认、持久化、启停/删除自己的用户级技能，以及跨会话自动加载使用的完整行为契约，含授权、隔离、配额、安全校验与审计；并定义**全局只读技能层**（管理员维护、全体用户可用、同名个人覆盖、fork 落地为个人技能）与**管理员维护接口**的授权边界。

### Modified Capabilities
- `harness-agent-runtime`: HarnessAgent 装配新增按用户的技能仓库来源，使用户级技能在所有会话被发现；技能管理写工具纳入既有默认拒绝/本轮授权与审计边界，会话隔离与沙箱投影口径补充技能目录说明。
- `rdmp-dialogue-tool-calling`: 对话可调用的受控工具目录新增技能管理工具（只读查询与写管理区分），写操作遵循与现有写工具相同的 `allowedTools` 显式授权、中文拒绝回执与调用上下文传递规则；不改变 RDMP 四/五工具的既有契约。

## Impact

- **后端模块**：`echannel-agent-runtime`（`HarnessAgentFactory` 装配全局+用户双技能仓库、新增技能管理工具（含 fork）与 `UserSkillStore`、校验器、配置属性、授权策略 `HarnessPermissionPolicy`/`AgentScopeDialogueRuntime` 工具注册）；`echannel-agent-app`（新增技能包上传/管理 REST 接口与 `/api/v1/admin/skills/**` 管理员接口、接入 Bearer 认证与 `@RequireRole("ADMIN")`、`ChatRequest` 授权字段透传，如需要）；`echannel-agent-common`（认证组件下沉：`AuthFilter`/`AuthInterceptor`/`@RequireRole`/`AuthContext`/Bearer 校验抽象，token 解析经 rdmp REST 或共享 DB）；`echannel-agent-web`（上传组件、技能确认/结果卡片、全局技能卡片与 Fork、授权勾选、管理员「全局技能」视图、`http.ts` token 注入范围扩大）。
- **API**：新增 `/api/v1/skills`（用户上传/列表/详情/启停/删除，经网关 `/api/agent/**` 或直连单体 `/api/v1/**`，受现有 traceId/用户头约束）；新增 `/api/v1/admin/skills/**`（ADMIN 维护全局技能，需 Bearer + `@RequireRole("ADMIN")`，内部通道 `X-Internal-Token` 放行）；`/api/v1/chat/stream` 请求体可能新增技能管理授权项，保持向后兼容（缺省=不授权）。
- **存储**：新增本地用户技能目录（默认 `./data/user-skills/`）与全局技能目录（默认 `./data/skills-global/`），加入 `.gitignore` 与挂载卷；多副本部署需共享卷或对象存储，本期明确单机/共享文件系统前提；不新增数据库表（全局/个人技能均为文件系统，管理员维护走既有登录态与角色，不建新表）。
- **依赖**：复用 AgentScope 2.0.5 既有 `FileSystemSkillRepository` 能力（全局+用户双仓库按注册顺序装配，同名个人覆盖全局），JDK 自带 zip/校验 API，原则上不引入新依赖；认证组件下沉 common 复用 rdmp 既有 `AuthService`/`@RequireRole` 语义，不新引入鉴权框架。
- **安全**：新增文件上传与解压面，是本期主要风险点（路径穿越、zip 炸弹、恶意脚本、提示词注入）；技能正文作为提示词资源加载，需明确不赋予任何额外工具权限，不绕过 `GuardedModelGateway` 与写授权；**全局层为只读面**，个人对话工具写目标必须解析到个人目录，任何指向全局的写默认拒绝；管理员接口 Bearer + 角色校验，非 ADMIN 零写入。
- **文档**：`README.md` 对话能力/配置章节、`.claude/skills/dev-standards/SKILL.md`（如引入新模块/新接口需同步条款与版本）、`openspec/specs` 主规格同步。
