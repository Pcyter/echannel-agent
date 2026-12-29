# 改造基线与验证记录

变更：`adopt-required-args-constructor`｜记录时间：2026-12-27 17:50（UTC+8）

## 1. 环境说明（重要）

公司制品库 `http://artifact.nc.rdcloud.4c.hq.cmcc:80/artifactory/echannel_virtual` 在当前网络下连接超时，`mvn` 默认与 `-o` 纯离线均失败（`Non-resolvable import POM: spring-boot-dependencies:4.2.1`）。本地 `~/.m2/repository` 已有全部依赖，但 `_remote.repositories` 标记的仓库 id 与当前配置不一致，故统一用**跳过来源标记的离线模式**：

```
mvn -B -o -llr <goal>
```

`-llr` 只让 Maven 忽略"该产物来自哪个仓库"的记账，不改变依赖版本，也不触发任何下载。

## 2. 改造前基线

| 命令 | 结果 |
| --- | --- |
| `mvn -B -o -llr -DskipTests compile` | BUILD SUCCESS，11.1 s，10 个模块全绿 |
| `mvn -B -o -llr test` | BUILD SUCCESS，1:13 min，**用例 388、失败 0、错误 0** |

分模块用例数（`Tests run:` 汇总行，按构建顺序）：config 16、core 27、model 16、runtime 145、app 46、rdmp 40、gateway 28、graph 70，合计 388。

原始日志：`.baseline-compile-llr.log`、`.baseline-test.log`（仓库根，未提交）。

## 3. 字段声明顺序核对（tasks 1.2）

结论：36 个目标类的 final 字段声明顺序与既有构造器参数顺序**逐项一致**，无需调整字段顺序。

需要人工确认的两处已确认：

- `AnthropicMessagesGateway`：字段是 `protected final client / model / anthropicVersion`（不是 private，脚本首轮未匹配），顺序与 protected 构造器参数一致；改用 `@RequiredArgsConstructor(access = AccessLevel.PROTECTED)`。
- `RequirementCreateTool`：`createdIntents` 为已初始化的 final 字段（`= new ConcurrentHashMap<>()`），Lombok 会排除，生成的构造器仍只有 `rdmpClient` 一个参数，与现构造器一致。

## 4. 改造后验证

### 4.1 全量回归（tasks 10.1）

| 命令 | 结果 |
| --- | --- |
| `mvn -B -o -llr test-compile` | BUILD SUCCESS（`clean test-compile` 通编后复跑确认） |
| `mvn -B -o -llr test` | BUILD SUCCESS，**用例 388、失败 0、错误 0** |

分模块用例数与基线**完全一致**：config 16、core 27、model 16、runtime 145、app 46、rdmp 40、gateway 28、graph 70，合计 388（基线同为 388）。日志：`.after-test.log`。

### 4.2 容器装配（tasks 10.2）

`com.nxch.agent.app.AgentApplicationTests`（Spring 上下文启动）通过：`Tests run: 1, Failures: 0, Errors: 0, Time elapsed: 9.192 s`。启动过程未出现 "No default constructor found" 与 "expected single matching bean" 类错误。

### 4.3 残留检查（tasks 10.3）

在 `*/src/main/**/*.java` 上检索 `new DefaultMasker()`、`this(new ChatTurnOrchestrator`、`@Autowired`：

- `new DefaultMasker()`：0 命中（原 4 处 `new` 中的 2 处 Masker 回退已清零）。
- `this(new ChatTurnOrchestrator`：0 命中（`ChatController` 4 参测试构造器已删）。
- `@Autowired`：6 命中，全部符合"A2-6②"口径——4 处是本次保留的窄参数生产构造器（`GatewayRouteResolver` 的 `GatewayMvcProperties` 构造器、`RateLimitFilter` 的 `GatewayProps` 构造器、`ChatStreamController` 的 2 参构造器、`ApprovalWorkflowService` 的单参构造器），2 处是 A2-6④ 例外（`ApprovalService` 与 `A2aTaskStore` 的 `@Value` 标量入口构造器）。

### 4.4 过程中需要说明的一处测试适配

`RequirementWorkflowToolServiceTest` 直接 `new` 业务服务，而工具清单登记已按 D5 移到 `@PostConstruct`，故在该测试 `setUp` 里显式调用一次 `registerToolCatalog()`。这是容器生命周期与手工装配的差异，不是行为变更：容器内仍在装配完成后登记，MCP 工具清单与授权判定结果不变（该模块 40 个用例全通过）。

