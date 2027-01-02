# Tasks

## 1. 核心模型层（echannel-agent-core）

- [x] 1.1 新增 `ModelContentBlock`（type: `text` / `image_url`，payload 为文本或 Data URI/URL）并为 `ModelMessage` 增加可空 `contentBlocks` 字段，保留原 `content` 与工厂方法；验证：core 模块 `mvn -pl echannel-agent-core test` 通过，既有 `ModelMessage` 构造点零改动
- [x] 1.2 在 `RawModelGateway` 增加 `supportsMultimodal()` 能力位（默认 false；DashScope 按所配模型返回 true，Ollama 返回 false）；验证：core 模块单元测试覆盖两种默认行为
- [x] 1.3 `DashScopeRawModelGateway` 在 `contentBlocks` 非空时按 OpenAI content 数组序列化（`text` + `image_url`），为空时维持原字符串路径；验证：新增/扩展网关测试断言请求体含 `image_url` 块且纯文本路径不变
- [x] 1.4 `GuardedModelGateway` 对 `contentBlocks` 的 `text` 块执行既有 Masker/L2 检测，并将附件块体积计入口径 `maxPayloadBytes`；验证：单元测试覆盖文本块脱敏与超限拒绝
- [x] 1.5 文本通道（Ollama/Anthropic/Newland）收到含 `image_url` 块的消息时丢弃附件块并保留文本，不抛异常；验证：各网关单元测试覆盖降级路径

## 2. 后端应用层（echannel-agent-app）

- [x] 2.1 新增 `AttachmentService`（接口 + 本地磁盘实现：落盘目录 `agent.attachment.dir`、按 `userId/attachmentId` 组织、元数据存 Redis 或内存、TTL 清理任务）；验证：服务层单元测试覆盖存取、归属校验与过期清理
- [x] 2.2 新增 `AttachmentController`：`POST /api/v1/chat/attachments`（multipart，类型白名单 png/jpg/jpeg/webp/pdf/txt/md、大小上限默认 10 MB）与 `GET /api/v1/chat/attachments/{id}`（校验归属用户后返回文件流），错误返回可读文案；验证：MockMvc 测试覆盖成功上传、非法类型拒绝、超限拒绝、跨用户访问拒绝
- [x] 2.3 为 `ChatRequest` 增加 `List<AttachmentRef> attachments`（attachmentId + fileName + contentType），并沿 `AgentRequest` 链路透传至运行时；验证：`ChatControllerTest`/`ChatTurnOrchestratorTest` 覆盖携带附件的请求契约
- [x] 2.4 在 core/app 引入 Apache PDFBox，实现文档附件文本提取（TXT/MD 直读、PDF 提取，上限默认 32 KB 截断并标记，提取失败返回可读提示）；验证：单元测试覆盖 TXT、PDF 提取与扫描件失败分支
- [x] 2.5 `ChatTurnOrchestrator` 构建模型消息时把附件转成内容块注入用户消息；通道 `supportsMultimodal()` 为 false 时丢弃附件块并在回复附加「附件内容未参与本轮理解」提示；验证：编排器测试覆盖多模态注入与降级提示
- [x] 2.6 `ChatTurnOrchestrator` 实现同会话内每轮重注入：按 `(userId, sessionId)` 从会话/历史收集仍在保留期内的附件引用，按 `attachmentId` 取回内容并转块注入本轮用户消息，文档提取文本按内容哈希缓存；验证：多轮编排器测试覆盖第二轮追问无需重传附件仍能引用图片/文档
- [x] 2.7 重注入的过期与超限处理：附件过期/取不回时跳过注入并附加「此前的附件已过期，如需继续分析请重新上传」提示；重注入使单轮 payload 超 `maxPayloadBytes` 时按从新到旧截断并提示精简；验证：编排器测试覆盖过期追问与超限截断分支
- [x] 2.8 `ConversationTurn`/会话历史 DTO 用户消息追加可空 `attachments` 引用三元组，历史回填在附件过期时返回占位信息不报错；验证：历史相关测试覆盖带附件还原与过期占位

## 3. 前端（echannel-agent-web）

- [x] 3.1 `types.ts` 新增 `AttachmentRef`/`AttachmentUploadResult`；`client.ts` 新增 `uploadAttachment(file)` 并让 `chat`/`chatStream` 接受 `attachments` 参数；验证：`npm run typecheck` 通过
- [x] 3.2 `ChatPanel.vue` 输入区增加附件条与入口：粘贴图片（paste 事件读取图片文件）、文件选择按钮、客户端 canvas 压缩（最长边 ≤ 2048px、JPEG 0.85）、缩略图与删除按钮；验证：`npm run build` 通过且手工验证粘贴截图后出现缩略图
- [x] 3.3 发送逻辑合并附件与文本：有附件无文本可正常发送，无文本无附件仍拦截；请求体携带附件引用；验证：手工发送纯附件与图文混合各一轮，网络请求含 `attachments`
- [x] 3.4 用户消息气泡展示附件缩略图/文件名，历史回填按引用还原，附件过期显示占位提示；验证：手工刷新历史会话查看还原效果

## 4. 集成验证

- [ ] 4.1 端到端冒烟：粘贴报错截图提问、上传 PDF 提问、上传 2 张图验证模型回答体现多模态理解；验证：对话回复与网络请求日志符合预期
- [ ] 4.2 回归：纯文本对话（同步 + 流式）、历史列表/详情、幂等重试不受影响；验证：后端 `mvn test` 与前端 `npm run build` 全绿

## Workflow follow-up

- Archive the change after the project's review requirements are satisfied.
- Verify the archived result.
