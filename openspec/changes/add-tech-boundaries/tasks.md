# Tasks

## 1. 新增「技术选型边界」章节

- [x] 1.1 在 `P8` 之后、"维护"之前插入 `## 技术选型边界（本项目不做的事）`，含引言 + `B1`–`B8` 八条，每条形如"不做 X，做 Y（出处）"
- [x] 1.2 事实核对：B1 指向 `${RDMP_BASE_URL}` 与 `agent.a2a.runtime-url`；B2 指向 `echannel-agent-config` 与 `datasource.yml` 的 env 占位；B4 指向单库 `rdmpdb`；B5 指向 `ChatStreamController` 的 `ScheduledExecutorService`；B6 指向 Jackson 2.21.8
- [x] 1.3 用词体检：`echannel-cloud` 命中 **0**、`Feign|P9` 命中 **0**；剩余的"迁移/对齐"仅指"存量迁移除外"与"与 Boot BOM 对齐"，无外部项目指向

## 2. 版本与校验

- [x] 2.1 版本升 v1.0.4（frontmatter / 标题 / 版本行三处）+ 变更日志一条
- [x] 2.2 条款级计数：`^- 【强制】` 67、`^- 【推荐】` 11（B 段贡献 7+1，共 196 行）；`openspec validate --all` 18 项全过
- [x] 2.3 行尾复核：LF（CRLF 计数 0）
