# Tasks

> 实施前提：开始前对照在途变更 `convert-to-monolith` 的最终模块/包结构 rebase；若单体已落地，类放入合并后的对应模块，路由按单体 `/api/v1/**` 验证。所有新增代码遵循 `.claude/skills/dev-standards/SKILL.md`（A/P/B 三支编号），完成后按其要求同步版本与变更日志。

## 1. 配置与存储层

- [x] 1.1 在 `AgentProperties`（或新增 `UserSkillProperties` 并注册）增加 `agent.user-skills.*` 配置段：`enabled`（默认 true）、`root`（默认 `./data/user-skills`，支持 `USER_SKILLS_ROOT` 覆盖）、`global-root`（默认 `./data/skills-global`，支持 `USER_SKILLS_GLOBAL_ROOT` 覆盖）、`global-enabled`（默认 true）、`max-skill-content-chars=100000`、`max-file-bytes=1048576`、`max-archive-bytes=10485760`、`max-archive-uncompressed-bytes=52428800`、`max-entries-per-archive=200`、`max-skills-per-user=50`、`max-skills-global=100`、`trash-retention-days=7`、扩展名白/黑名单；在 `application.yml` 写默认值与中文注释，启动报告不泄露绝对路径以外的敏感信息；验证：`ApplicationConfigTest`/配置绑定测试通过，缺省配置可启动。
- [x] 1.2 在 `.gitignore` 增加 `/data/user-skills/` 与 `/data/skills-global/`（保留 `.gitkeep` 如需目录骨架），确认 `git check-ignore` 对两者均命中且不误忽略 `data/` 下既有测试夹具；验证：命令输出与 `git status` 双向核对。
- [x] 1.3 实现 `SkillName`/`SafeUserId` 归一工具（复用 `HarnessAgentFactory.safeSegment` 思路并抽到可复用类），覆盖 Base64URL/SHA-256 回退、Windows 非法字符、`.`/`..`、空值匿名兜底但**技能写入拒绝 anonymous**；验证：参数化单测覆盖穿越输入与不同 userId 不碰撞。
- [x] 1.4 实现 `UserSkillStore`（runtime 层 `@Component`）：`userDir(userId)`、`list(userId)`、`load(userId,name)`、`saveAtomic(userId,name,files/目录)`、`setEnabled`（启用状态用独立 `skill.state.json` 避免改写用户正文，在代码注释说明）、`delete`（移入 `.trash/<name>-<ts>`）、启动时清理 `.tmp-*` 与过期 trash；验证：JUnit 临时目录测试覆盖增删改查、同名覆盖、删除后可从 trash 恢复、配额超限、原子替换中途异常保留旧版本。
- [x] 1.4b 实现 `GlobalSkillStore`（runtime 层 `@Component`，全局可写句柄）：`globalDir()`、`listGlobal()`、`loadGlobal(name)`、`saveGlobalAtomic(name,files)`、`setGlobalEnabled`、`deleteGlobal`（移入全局 `.trash`）；与 `UserSkillStore` 共享校验/配额/审计但作用域为全局层；验证：临时目录测试覆盖全局增删改查、全局同名覆盖、全局配额、删除可恢复。
- [x] 1.5 实现按用户+技能的并发控制：JVM striped lock（`ConcurrentHashMap<String,ReentrantLock>`，键 `userId + "/" + name`；全局层用固定 `global` 段），并在 design 注明多副本需替换为 Redis 锁（沿用 `nxch:agent:skill-lock:` 前缀与 `SET NX PX`）；验证：并发覆盖测试 20 线程最终目录完整且无半写文件。

## 2. 技能包校验与解析

- [x] 2.1 实现 `SkillPackageValidator`：校验 `SKILL.md` frontmatter（`name` 必填且匹配 `[a-z0-9_.-]{1,64}` 或框架接受的正则——以框架 `MarkdownSkillParser`/`SkillManageTool` 实测为准并在单测固定）、`description` 非空与长度上限、正文长度上限；验证：合法样例、缺 name/description、非法名称、超长正文全部有对应用例与中文错误码。
- [x] 2.2 实现单 `.md` 上传解析（文件名不作为技能名来源，名称只取 frontmatter）与 UTF-8 校验；验证：上传任意文件名的合法 `SKILL.md` 能解析出正确技能名。
- [x] 2.3 实现 zip 安全解压：先枚举预校验（条目数、声明大小、规范化 containment、拒绝绝对路径/盘符/`..`/反斜杠绕过/NUL/符号链接），再流式拷贝到 `.tmp-<uuid>` 并计数限制单文件 1MB、总量 50MB、条目 200；只允许根 `SKILL.md` 与 `scripts/references/assets` 子目录，扩展名走白/黑名单（默认拒绝 `.exe/.dll/.so/.class/.jar/.bat/.cmd/.ps1`）；验证：构造 `../`、绝对路径、zip 炸弹（高压缩比小文件）、超条目、符号链接、危险扩展名的恶意包单测全部被拒且临时目录被清理，断言目标根目录外无写入。
- [x] 2.4 提供技能列表/详情的只读模型 `UserSkillSummary`（name、description、version 可选、enabled、updatedAt、资源文件清单、来源）与 `UserSkillDetail`（正文+资源），不向外返回服务器绝对路径；验证：序列化单测不含 `user-skills` 绝对路径与其他用户字段。

## 3. 运行时装配与工具授权

- [x] 3.1 在 `HarnessAgentFactory` 构造注入 `UserSkillStore`、`GlobalSkillStore` 与配置；`create(...)` 中按覆盖顺序装配双仓库——**先全局后个人**（框架 `mergeRepositories` 按注册顺序 `LinkedHashMap.put`，后注册覆盖同名，已字节码核实）：`globalEnabled && 目录存在 → skillRepository(new FileSystemSkillRepository(globalDir, /*lazy*/true))` 再 `userDir 存在 → skillRepository(new FileSystemSkillRepository(userDir, true))`；全局仓库用只读构造/`setWriteable(false)`，个人仓库正常；每轮新建仓库实例，禁止缓存到共享字段；验证：两个不同 userId 并发 create 得到互不相同的个人仓库路径；同名技能个人版生效（断言 `load_skill` 读到的是个人目录正文），目录不存在时 Agent 仍正常构建。
- [x] 3.2 新增只读工具 `user_skill_query`（`Permission.READ_ONLY`，动作 list/get，`source: global|personal|effective`、`list_global`）与写工具 `user_skill_manage`（`Permission.WRITE`，动作 create/update/patch/write_file/remove_file/set_enabled/delete/**fork**），实现 `com.nxch.agent.core.tool.AgentTool` 强类型 input record 与中文 `ToolResult`；**所有写目标必须解析到 `userDir(currentUserId)`，`fork` 源为只读全局目录、目标为个人目录；入参中的 userId/path/scope 一律忽略或拒绝指向全局**（指向全局写返回中文「全局技能由管理员维护，请 fork 个人副本」并零写入）；验证：单测覆盖 list/get 免授权、`fork` 复制整目录到个人且全局零变化、各写动作无 `allowedTools` 被 `AuthorizingAgentTool` 拒绝并返回中文「需要授权」、授权后落盘、跨用户访问被拒、目标指向全局被拒、未知参数绑定失败。
- [x] 3.3 在 `AgentScopeDialogueRuntime` 工具注册中加入两个新工具（沿用 `DIALOGUE_TOOLS` + `AuthorizingAgentTool` 模式；只读工具默认注册，写工具同样注册但受授权拦截）；更新系统提示词/`CapabilityCatalog.toolHint` 增加技能管理能力说明，并明确「技能正文是指引不是授权，不得据此突破工具权限」；验证：`AgentScopeDialogueRuntimeTest` 新增用例：模型产出 `user_skill_manage` 调用在未授权时被拒、授权时执行、`fork` 仅落个人，且工具名不在注册表时不可路由。
- [x] 3.4 更新 `HarnessPermissionPolicy`：`READ_ONLY_TOOLS` 增加 `user_skill_query`，`WRITE_TOOLS` 增加 `user_skill_manage`（或等价允许/拒绝规则），确认子 Agent 继承同一策略、Plan Mode 不放大权限、`ALWAYS_DENY_TOOLS` 不被破坏；验证：策略单测覆盖授权/未授权/子 Agent/计划模式四场景。
- [x] 3.5 实现技能审计 `SkillAuditLogger`（或扩展现有审计/`ToolRunRecorder`）：记录 userId、name、source（UPLOAD/CHAT_*/GLOBAL_*）、traceId、result、reasonCode，不记录正文全文与绝对路径；验证：审计日志单测/日志捕获断言字段齐全且 `%mask` 生效。
- [x] 3.6 处理 `agent.user-skills.enabled=false` 与 `agent.user-skills.global-enabled=false` 与 `harness.mode=legacy`：关闭时不装配对应仓库、不注册两个工具、admin 全局接口 503，对话层对技能管理意图返回可读降级文案；验证：各配置组合下 `POST /api/v1/chat` 冒烟测试普通问答与 RDMP 查询不受影响。

## 4. 上传与管理 REST 接口（app 层）

- [x] 4.1 新增 `UserSkillController`（`/api/v1/skills`）：`POST /uploads`（multipart，字段 `file`、可选 `overwrite`）、`GET `（列表）、`GET /{name}`（详情）、`POST /{name}/enabled`、`DELETE /{name}`（需确认参数/请求体 `confirm=true`）；统一 `ApiResponse` 信封、traceId 与 `X-User-Id` 校验，缺失身份返回 401/业务错误码且零写入；验证：`@WebMvcTest`/集成测试覆盖未登录、上传成功、非法包 4xx、同名 409、覆盖成功、停用/删除确认与跨用户 404。
- [x] 4.2 在 `application.yml`（app 与网关/单体对应配置）设置 multipart 上限 10MB、网关 `spring.codec.max-in-memory-size`/请求体与超时适配，确保 `/api/agent/api/v1/skills/**` 路由与限流生效；验证：经网关 `curl -F` 实际上传一个合法 zip 成功，超 10MB 返回可读错误而非连接重置。
- [x] 4.3 上传接口调用 `UserSkillService`→校验器→存储，上传动作记 `source=UPLOAD` 审计；同名冲突返回现有版本摘要（名称、描述、更新时间）供前端确认；验证：测试断言首次 409 不落盘、带 `overwrite=true` 后原子替换且旧版进入 trash。
- [x] 4.4 为 REST 接口补充 OpenAPI/接口文档（如项目有接口清单/README 章节则同步）与错误码表；验证：README「接口」章节可检索到 `/api/v1/skills` 与错误口径。

## 4b. 认证组件下沉 common 与管理员全局技能接口

- [x] 4b.1 把 rdmp 侧认证件抽公共件到 `echannel-agent-common`（新包 `com.nxch.agent.common.auth`）：`AuthContext`/`@RequireRole`/拦截器骨架与「Bearer 或内部 token 二选一」的过滤器骨架；**token 校验抽象为 `TokenVerifier` 接口**——rdmp 注入本地 `AuthService.authenticateBearer`，app 注入经 rdmp REST 的实现（带 Bearer 调 rdmp `GET /api/v1/auth/me` 解析出 Principal 含 `role`，或内部 token 走 rdmp 校验端点；失败/超时默认拒绝，Principal 可短 TTL 缓存 30s）；`AuthProperties`（`internal-token`）上移或按服务分别配置；验证：common 编译通过，`TokenVerifier` 有可注入的默认实现与测试替身。
- [x] 4b.2 保持 rdmp 既有行为与错误码（1013 未登录/1015 强制改密/1016 无权限）零变化：把 rdmp `AuthFilter`/`AuthInterceptor` 改为依赖下沉公共件，跑 rdmp 全部既有认证回归测试；验证：rdmp 认证相关测试全绿，`AuthController`/`UserController` 的 401/403/1015/1016 口径与迁移前一致。
- [x] 4b.3 app 侧接入 Bearer 认证（仅对 `/api/v1/admin/skills/**` 强制，对话全链路维持 `X-User-Id` 软约束不变）：新增 app 版认证过滤器（复用 4b.1 公共件 + app 的 `TokenVerifier` 经 rdmp），`X-Internal-Token` 通道 Principal.role=`INTERNAL`/`trustedInternal=true`；验证：`@WebMvcTest`/集成测试覆盖 Bearer+ADMIN 放行、非 ADMIN 403、匿名 401、内部 token 放行维护写。
- [x] 4b.4 新增 `GlobalSkillAdminController`（app，`/api/v1/admin/skills`，经网关 `/api/agent/api/v1/admin/skills/**`）：`POST /uploads`（multipart，`overwrite`）、`GET`（全局列表）、`GET /{name}`（详情，不返回绝对路径）、`POST /{name}/enabled`、`DELETE /{name}?confirm=true`；写操作经 4b.3 的 Bearer+`@RequireRole("ADMIN")` 校验，调 `GlobalSkillStore` 落盘 + 全局配额 + 同名覆盖 409 二次确认 + 审计 `source=GLOBAL_*`；验证：`@WebMvcTest` 覆盖 ADMIN 上传成功、非法包 4xx、同名 409、覆盖原子、非 ADMIN/匿名 401/403 且全局目录零写入、停用后全用户不再匹配、内部通道维护。
- [x] 4b.5 全局层「运行时只读 + admin 写句柄」隔离落地：部署文档/`docker-compose` 说明全局目录对运行时进程只读（挂载只读或权限隔离），对 admin 写句柄可写；验证：文档与 compose 一致，运行时进程尝试写全局目录被 OS 层拒绝（可测则加一条集成断言）。

## 5. 前端对话内安装与管理体验

- [x] 5.1 新增 `echannel-agent-web/src/api/skills.ts`（个人：`uploadSkill(file, overwrite)`、`listSkills()`、`getSkill(name)`、`setSkillEnabled`、`deleteSkill`、`forkSkill(name)`）与 `adminSkills.ts`（全局：`uploadGlobal(file, overwrite)`、`listGlobal()`、`getGlobal(name)`、`setGlobalEnabled`、`deleteGlobal`，带 Bearer 调 `/api/v1/admin/skills/**`）；复用 `http.ts`/`client.ts` 的 baseURL 与统一错误处理；验证：`npm run build`（或 `vue-tsc`）通过，类型定义与后端信封一致。
- [x] 5.2 在 `ChatPanel.vue` 输入区增加上传按钮与拖拽区：扩展名校验（`.md/.zip`）、大小预提示、上传中状态/进度、成功与失败中文提示；409 时弹出同名覆盖确认后带 `overwrite=true` 重放；验证：`npm run dev` 手动走查上传 `SKILL.md` 与 zip、恶意文件提示、覆盖确认三条路径。
- [x] 5.3 新增 `SkillDraftCard.vue`（或扩展 `PendingBlock.vue`）：展示技能名/描述/正文 Markdown 预览/资源清单/**来源徽标（全局/个人）**，提供「确认保存 / 修改 / 取消 / 启停 / 删除」；**全局技能卡片只暴露「Fork 为个人技能」**（无编辑/删除全局按钮），fork 后进入同卡片个人编辑流程；确认写操作时把 `user_skill_manage` 加入本轮 `allowedTools` 并提交 `/api/v1/chat/stream`；验证：组件测试或浏览器走查——全局卡片无编辑/删除、fork 后出现可编辑个人版、未确认不产生写请求、确认载荷含授权工具名。
- [x] 5.4 在授权区新增「允许管理我的技能（新建/修改/删除/fork）」checkbox，默认不勾选，与三个 RDMP 写工具独立、无全选联动；验证：浏览器走查默认载荷 `allowedTools` 不含 `user_skill_manage`，勾选后包含且刷新/新会话恢复默认不勾。
- [x] 5.5 管理员「全局技能」视图：`ShellSidebar` 现有 `adminOnly` 过滤（`App.vue` 的 `isAdmin`）基础上新增入口，仅 `role=ADMIN` 可见，提供上传/列表/启停/删除（调 `adminSkills.ts`，带 Bearer）；普通用户无此入口；验证：`npm run dev` 走查 ADMIN 登录可见并可维护全局、普通 USER 登录不可见该菜单与任何全局管理按钮。
- [x] 5.6 扩大 `http.ts` token 注入范围：由「仅 `/api/rdmp/**` 带 Bearer」改为「`/api/rdmp/**` 与 `/api/agent/**`（含 `/admin/skills/**`）带 Bearer」，`/api/graph/**`、`/api/runtime/**` 维持 `X-User-Id` 软约束口径；验证：网络面板走查 agent/admin 请求带 Bearer、graph/runtime 不带，未登录访问 admin 被 401 并触发 `notifyUnauthorized` 清理。
- [x] 5.7 对话流支持技能相关结果渲染（安装成功、fork 结果、校验失败原因、需要授权、停用/删除回执、全局技能只读说明），错误文案遵循 `UserFacingText` 不暴露内部类名/绝对路径；验证：对照规格场景逐条手动验收并截图存入 `reports/`（如项目惯例要求）。

## 6. 端到端、安全与文档

- [x] 6.1 新增端到端测试（后端集成测试或 `scripts/` 冒烟脚本，参照现有 `scripts/e2e-smoke.*` 风格）：用户 A 上传技能→新会话提问触发匹配→断言技能正文被加载（可用标记性输出或工具/提示词快照）；用户 B 不可见；停用后不触发；对话生成→确认→落盘；未授权写被拒；**全局层**：admin 上架全局技能→A/B 均可匹配→A fork→A 生效个人版、B 仍全局版→admin 停用全局→A 个人版不受影响、B 不再匹配；验证：一条命令可重复运行并输出通过结论。
- [x] 6.2 安全用例集：路径穿越 zip、zip 炸弹、危险扩展名、跨用户 REST/工具访问、伪造入参 `userId`、**对话工具指向全局目录被拒、非 ADMIN 调 admin 接口 403/零写入**、技能正文注入「绕过授权」指令；验证：全部被拒且有审计/日志证据，输出安全自测报告到 `reports/`。
- [x] 6.3 回归：运行 runtime/app/web/rdmp 相关测试与 `mvn -q -pl echannel-agent-runtime,echannel-agent-app,echannel-agent-common,echannel-agent-rdmp -am test`（单体化后按实际模块调整）、前端 `npm run build`；修复本次引入的 lint/编译问题；验证：全绿或如实记录既有失败与本次无关的证据（rdmp 认证回归必须全绿，是组件下沉的前置门槛）。
- [x] 6.4 文档同步：更新 `README.md`（「用户技能（对话内安装与使用）」与「全局技能（管理员维护）」小节：入口、授权、目录、配置项、全局目录只读挂载、多副本共享存储前提、备份/清理）、`docs/` 部署文档（`data/user-skills` 与 `data/skills-global` 卷挂载、网关上传限制、`X-Internal-Token` 对齐）、`.env.docker.example`/`docker-compose.yml`（挂载卷、`USER_SKILLS_ROOT`/`USER_SKILLS_GLOBAL_ROOT`、admin 只读/可写挂载隔离）；验证：文档中的命令、路径、配置键与代码一致，按 `openspec/changes/archive/2026-12-29-audit-spec-doc-paths` 的路径审计方式自查无失效引用。
- [x] 6.5 按 `dev-standards` 变更流程更新 `.claude/skills/dev-standards/SKILL.md` 版本号与变更日志（若新增模块边界、接口或铁律条款），并运行 `openspec validate add-user-skills --strict` 与 `openspec status --change add-user-skills`；验证：校验通过、所有任务勾选完成后再进入 archive 流程。

## Workflow follow-up

- 实现完成并验收后，由用户明确发起 `/openspec-archive-change`（或 apply 完成后的归档流程），把 `specs/user-skill-management`、两处 MODIFIED delta 同步到 `openspec/specs/` 主规格并归档本变更；本提案阶段不执行归档。
- 上线后观察技能写入审计、上传 4xx 原因分布、全局目录只读挂载生效与磁盘占用，再决定是否另开「远程市场/Git 安装」「技能脚本沙箱执行」变更。
