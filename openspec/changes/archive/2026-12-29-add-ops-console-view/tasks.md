# Tasks

## 1. 运维台视图

- [x] 1.1 新增 `echannel-agent-web/src/views/StatusView.vue`：`Promise.all` 拉取 `api.summary()` 与 `api.tools()`，渲染 5 张摘要卡与工具表格；验证：`npm run build` 内 `vue-tsc --noEmit` 通过，Vite 编译 `/src/views/StatusView.vue` 返回 200
- [x] 1.2 工具清单权限标签与汇总：`READ_ONLY`→只读（success）、`WRITE`→写操作（warning）、未知取值原样显示；表头上方「共 N 个：只读 x、写操作 y」与「写操作默认拒绝需显式授权」；验证：浏览器实测出现 6 行、绿/橙标签各 3 个，汇总行文案一致
- [x] 1.3 失败态与刷新：错误时清空摘要与工具、顶部 `el-alert` 显示「运维接口暂不可达」+ 原因，右上最近刷新时间与刷新按钮（loading 禁用）；验证：把请求打到不存在的路径时页面出现该提示且表格显示「暂无工具数据」，无任何工具行

## 2. 控制台接入

- [x] 2.1 `App.vue` 视图枚举扩为 `requirements | dicts | graph | status`，顶栏新增「运维台」入口且当前视图隐藏自身；验证：从需求视图点「运维台」进入该页，顶栏只剩另三个入口
- [x] 2.2 `onMounted` 深链白名单扩为 `graph | status | dicts`；验证：访问 `?view=status` 直达运维台并自动加载，访问 `?view=dicts` 直达字典视图
- [x] 2.3 修订 `App.vue` 文件头注释中的顶栏约定（「至多两个文字按钮」→「至多三个」）并说明运维台的数据来源；验证：注释内容与顶栏实际入口数一致

## 3. 文档

- [x] 3.1 `echannel-agent-web/README.md`「页面」段改为四视图、补运维台条目与 `?view=` 深链说明；验证：段内视图数与 `App.vue` 一致
- [x] 3.2 根 `README.md` 端口表的前端控制台一行改为「需求 / 字典 / 流程 / 运维台；对话在右下浮动抽屉」；验证：与当前顶栏及抽屉实际形态一致

## 4. 验收

- [x] 4.1 `npm run build`（含 `vue-tsc --noEmit`）退出码 0，无新增构建告警；验证：构建日志显示产物与退出码 0
- [x] 4.2 成功态浏览器实测：5 张摘要卡为 `beta / newland / memory / 6 / L1`，工具表 6 行（3 只读、3 写），统计行与「最近刷新」时间正常，截图留存于 `logs/ops-console-status.png`
- [x] 4.3 失败态浏览器实测：接口不可达时只显示提示条与空态，未出现占位或伪造数据

## Workflow follow-up

- 归档本变更，并在归档前把两份 delta 同步进主规格（新增 `ops-console-view`，修正 `rdmp-requirement-management` 的视图枚举场景）。
- 提交 Git（不含工作区中非本变更引入的 `echannel-agent-common/pom.xml` 改动）。
