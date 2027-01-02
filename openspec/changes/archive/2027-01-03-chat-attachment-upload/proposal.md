# Proposal

## Why

当前 AI 对话框仅支持纯文本输入（`textarea` + `ChatRequest.input` 字段），用户无法粘贴截图或上传文档让助手识别内容。而底层模型（Agnes-3.0-Flash）已具备图像 URL 和视频画面输入能力，前端与后端链路尚未打通附件传递，限制了多模态问答的使用场景（如粘贴报错截图求诊断、上传需求文档让助手解读）。

## What Changes

- **前端输入区新增附件入口**：在 `ChatPanel.vue` 的输入区增加附件上传区（支持粘贴图片、点击选择图片/文档），附件以缩略图形式展示在输入框上方，可删除；发送时将附件与文本一并提交
- **后端 `ChatRequest` 扩展附件字段**：新增 `attachments` 字段（图片 Base64 Data URI 或文件路径标识 + MIME 类型），前端上传的附件先经后端独立上传接口落盘/暂存，`ChatRequest` 中引用其标识
- **新增附件上传接口**：`POST /api/v1/chat/attachments`，接收 `multipart/form-data`，校验文件类型与大小上限，返回附件标识（`attachmentId` + 访问 URL 或 Data URI）
- **模型网关透传多模态内容**：`DashScopeRawModelGateway` / `OllamaRawModelGateway` 在构建 `messages` 时，将附件以 `image_url` / `video_url` 内容块形式写入请求体，而非仅纯字符串
- **历史回填兼容**：`ChatTurnOrchestrator` 写历史时保留附件引用信息；`ConversationDetail` 还原时前端能渲染附件缩略图
- **同会话内每轮重注入**：后续追问无需重新上传附件，编排器从会话/历史取回仍在保留期内的附件内容，每轮重新注入模型请求；过期或超限时跳过并给出可读提示
- **降级路径**：模型通道不支持多模态时，附件内容降级为文字提示（如「附件内容未参与本轮理解」），不影响文本部分正常作答

## Capabilities

### New Capabilities
- `chat-attachment-upload`: 用户可粘贴图片或上传文档附件至对话输入区，附件随文本一并提交给模型；后端提供独立的附件上传接口与多模态内容透传链路；历史回填可还原附件引用

### Modified Capabilities
- `chat-conversation-history`: 历史详情需还原用户轮次中携带的附件引用（缩略图 + 文件名），而非仅纯文本
- `model-channel-output-integrity`: 模型网关需支持多模态内容块（`image_url`、`video_url`）的构建与降级

## Impact

- **前端**：`ChatPanel.vue`（输入区 + 附件展示 + 发送逻辑）、`client.ts`（新增附件上传 API + `chat`/`chatStream` 扩展）、`types.ts`（附件 DTO）
- **后端 app 层**：`ChatRequest`（新增 `attachments` 字段）、`ChatController` / `ChatStreamController`（透传附件）、新增 `AttachmentUploadController`
- **后端 runtime 层**：`ChatTurnOrchestrator`（会话写入时保存附件引用）、`AgentRequest`（扩展附件列表）
- **后端 core 层**：`ModelMessage`（content 类型从 `String` 扩展为支持多模态内容块）、`DashScopeRawModelGateway` / `OllamaRawModelGateway`（构建多模态请求体）、`GuardedModelGateway`（附件脱敏/校验策略）
- **文件存储**：需确定附件落盘位置（本地磁盘 / 对象存储 / Redis 暂存）与保留策略
- **安全**：附件需过现有的 `Gatekeeper` 门槛策略（`maxPayloadBytes`）与 `Masker` 脱敏
