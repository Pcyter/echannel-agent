# Design

## Context

当前链路是纯文本的：`ChatPanel.vue` 的 `textarea` 只提交字符串，`ChatRequest(sessionId, input, allowedTools, maxRounds)` 无附件字段，`ModelMessage` 是 `record ModelMessage(String role, String content)`，各模型网关（DashScope/Ollama/Anthropic/Newland）都把 content 按纯字符串序列化。项目内不存在任何文件上传/落盘基础设施（会话历史走 memory/Redis，无对象存储依赖）。模型侧 Agnes-3.0-Flash 已支持 `image_url` / `video_url` 内容块输入，链路缺口在前后端透传。

## Goals / Non-Goals

**Goals:**
- 输入区支持粘贴图片、选择文件（图片/PDF/TXT/MD）上传附件，发送时附件随文本提交
- 后端提供附件上传与访问接口，附件内容以多模态内容块形式透传至模型通道
- 历史回填可还原附件引用；不支持多模态的通道可降级
- 对既有纯文本链路完全向后兼容

**Non-Goals:**
- 视频输入（spec 中 `video_url` 仅作为内容块类型保留，V1 不开放视频附件入口）
- 对象存储（OSS/S3）后端；OCR 识别扫描件；附件的协作分享与二次编辑

## Decisions

### 1. 两段式「先上传、后引用」而非聊天请求内联 multipart
附件经独立接口 `POST /api/v1/chat/attachments`（multipart）上传，返回 `attachmentId`；`ChatRequest` 新增 `List<AttachmentRef> attachments`（attachmentId + 文件名 + 类型）引用之。

- **理由**：聊天链路（`/chat`、`/chat/stream` SSE）保持 JSON 契约不变，SSE 回退/重试幂等逻辑（`X-Task-Id`）不受影响；上传失败可单独重试，不必整轮重发；`attachmentId` 可被历史与幂等回放引用。
- **备选（拒绝）**：聊天请求直接带 multipart 文件——会同时改动 SSE 与同步两个端点契约、破坏现有 `httpStream` 封装，且重试语义复杂化。

### 2. 附件存储：本地磁盘 + 元数据，`AttachmentService` 抽象存储缝
- 文件落盘到可配置目录（`agent.attachment.dir`，默认 `./data/attachments`），按 `userId/attachmentId` 组织；元数据（文件名、MIME、大小、上传时间、会话关联）存 Redis（可用时）或内存 `ConcurrentHashMap`（与 `SessionStore` 的 memory/redis 双实现口径一致）。
- 访问：`GET /api/v1/chat/attachments/{id}` 校验归属用户后返回文件流；历史回填与模型调用均通过该标识取回内容。
- TTL 清理任务：附件保留期独立可配置（默认与对话历史一致 7 天）。
- **理由**：当前为单机 monolith 部署（见 `convert-to-monolith` 归档），磁盘是最简可靠选择；`AttachmentService` 接口预留对象存储后端替换缝。
- **备选（拒绝）**：文件直接存 Redis blob（大值驱逐风险、内存成本）；引入 OSS 依赖（基础设施超出本变更范围）。

### 3. 客户端压缩 + 服务端上限双闸口
- 前端粘贴/选择图片后，用 canvas 压缩至最长边 ≤ 2048px、JPEG 质量 0.85 再上传，控制 Base64 膨胀（10 MB 原始图 → 通常 < 1 MB 上传）。
- 服务端上传接口校验：类型白名单（png/jpg/jpeg/webp/pdf/txt/md）、大小上限（可配置，默认 10 MB）。
- **理由**：模型侧以 Data URI 接收图片，Base64 膨胀约 33%，必须在上游控制体积；守门 `maxPayloadBytes` 继续兜底。

### 4. `ModelMessage` 扩展为可携带内容块，不破坏既有构造点
新增 `ModelContentBlock`（type: `text` / `image_url`，payload 为文本或 Data URI/URL）；`ModelMessage` 增加可空字段 `List<ModelContentBlock> contentBlocks`，保留原 `content` 字符串字段与既有工厂方法。

- **理由**：仓库内 `ModelMessage` 构造/断言点极多（测试、会话恢复、脱敏 `masker.mask(raw).content()`），把 `content` 改为 Object 是 breaking 变更；可空追加字段让所有纯文本调用点零改动。
- **网关侧**：DashScope（OpenAI 兼容）content 数组格式原生支持 `text` + `image_url` 块；`GuardedModelGateway` 对块内 `text` 部分执行既有 Masker/L2 检测，图片部分计入口径 `maxPayloadBytes` 但不做文本脱敏（二进制无 L1 明文风险，L2 扫描列为风险项）。Ollama/纯文本通道收到含 `image_url` 块时按「不支持多模态」降级（见决策 6）。

### 5. 文档附件：提取文本转 `text` 块
- TXT/MD 直接读文本；PDF 用 Apache PDFBox 提取（新增依赖，版本跟随 Spring Boot BOM 管理）。
- 提取文本设上限（可配置，默认 32 KB，超出截断并附「内容过长已截断」标记）；提取失败（扫描件无文本层）时向用户返回可读提示，不静默丢弃。
- **理由**：与模型侧「文档 → 文本」的理解方式一致；不引入文档解析全家桶（表格/公式精读超出 V1）。

### 6. 通道能力降级由通道自声明
`RawModelGateway` 增加 `supportsMultimodal()` 能力位（DashScope 按所配模型能力，默认 true；Ollama 默认 false）。编排器在构建消息时发现附件块 + 通道不支持 → 丢弃附件块，回复附加「附件内容未参与本轮理解」提示；降级信息进入 `ChatResponse.degraded/degradeReason` 既有通道。

### 7. 历史持久化向后兼容
`ConversationTurn` 的用户消息结构追加可空 `attachments`（fileName + contentType + attachmentId 三元组），不存附件内容本身；前端历史回填渲染缩略图，attachmentId 取不到内容（已过期）时显示「附件已过期」占位。旧数据该字段为 null，零迁移。

### 8. 同会话内每轮重注入附件
在 `(userId, sessionId)` 维度下，编排器构建每一轮模型消息时，从会话/历史中收集此前各轮仍有效的附件引用，按 `attachmentId` 从 `AttachmentService` 取回内容并转成内容块，重新注入本轮用户消息（图片 → `image_url`、文档 → 提取文本 `text` 块）。附件已过期/取不回时跳过并附加提示。

- **理由**：用户追问「图里第二个按钮是什么」时无需重传附件，多轮体验与单轮一致；模型侧多轮对话本就允许在历史消息中携带 `image_url` 块。
- **约束**：重注入受保留期 TTL 与单轮 payload 上限（`maxPayloadBytes` + 单轮附件数上限）约束；超限时按从新到旧保留最近附件集合并提示精简。文档文本提取结果可缓存（按 attachmentId + 内容哈希），避免每轮重复解析 PDF。
- **备选（拒绝）**：仅当轮注入——追问需重新上传，体验割裂；仅在历史消息里保留块但丢弃存储——内存占用随会话增长且无 TTL 治理。

## Risks / Trade-offs

- **[多实例部署附件不可见]** 磁盘存储绑定单节点 → V1 单机部署前提写入配置文档；`AttachmentService` 接口已留对象存储替换缝，切换后端不改调用方。
- **[图片内嵌 L2 密钥（截图中的 token）]** V1 不对二进制做 L2 扫描，仅文本块与提取文本过 Masker → 文档记录限制；后续可加图片 L2 规则，守门口径不变。
- **[Data URI 撑爆模型输入上限]** 客户端压缩 + 单轮附件数量上限（默认 5 个）+ 守门 `maxPayloadBytes` 三道闸口，超限走既有「内容过长」拒绝文案。
- **[PDFBox 增加依赖体积]** 仅 core 模块引入，按需 class 加载，影响可忽略。
- **[历史附件引用悬空]** 附件过期早于历史保留期时出现悬空引用 → 历史回填已定义占位行为（spec：附件已过期时历史还原），前端不请求 404 资源。
- **[每轮重注入放大会话 token 与 payload]** 多轮追问持续携带全部历史附件会显著增加图片 token 消耗，且可能触达 payload 上限 → 单轮附件数上限 + 按从新到旧截断 + 文档提取结果缓存（不重复解析 PDF）；若后续成本敏感可加会话级开关或旧附件降级为文本摘要，不改变当前契约。

## Migration Plan

1. 新增端点与字段全部为追加式，无破坏性变更；发布顺序：后端（app/core 模块）先发，前端随后。
2. 回滚：前端隐藏附件入口即完成用户侧回滚；后端保留附件接口不产生副作用。
3. 无数据迁移：历史结构向后兼容（新增可空字段），旧会话原样可读。

## Open Questions

- 附件保留期默认值是否与对话历史 7 天对齐（倾向对齐，配置键独立）——实现期按默认对齐处理即可，不阻塞 spec。
- 图片是否需要服务端二次压缩兜底（客户端已压）——实现期视模型通道实际接受体积决定，不影响契约。
