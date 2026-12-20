# 接口契约：共享配置模块（config）

| 字段 | 值 |
|---|---|
| 域前缀 | 不适用（配置模块，无 HTTP 端点） |
| 后端 Provider | echannel-agent-config（jar 资源 + logback converter，无控制器） |
| 数据存储 | 不适用 |
| 前端文件 | 不适用 |

## 端点清单

无 HTTP 端点。本模块交付 classpath 资源配置 + 日志脱敏 converter，等价"接口"如下：

| 资源路径 | 用途 | 消费方 | 引用方式 |
|---|---|---|---|
| `classpath:config/datasource.yml` | MySQL 数据源参数（含 hikari） | rdmp | `spring.config.import` |
| `classpath:config/redis.yml` | Redis 连接参数 | app | `spring.config.import` |
| `classpath:config/logging.yml` | 三服务统一日志格式（含 `%mask`） | app / gateway / rdmp | `spring.config.import` |
| `classpath:config/logback-common.xml` | 日志落盘片段 + `%mask` conversionRule | app / rdmp | logback `<include>` |
| `com.nxch.agent.config.log.MaskingMessageConverter` | 按级别脱敏的 logback converter | 三服务 logback | `<conversionRule class=...>` |

## 配置契约（字段与口径）

> 关键约束：`spring.config.import` 导入文档的优先级**高于**声明导入的服务自身 application.yml。
> 因此功能文件只放"从服务抽取、无需服务侧再覆盖"的键，差异化键留在各服务自身文件。

| 键 | 来源文件 | 消费方 | 口径说明 |
|---|---|---|---|
| `spring.datasource.*` | config/datasource.yml | rdmp | 密码走 `RDMP_DB_PASSWORD` 环境变量，本地默认 123456 |
| `spring.data.redis.*` | config/redis.yml | app | 密码走 `REDIS_PASSWORD` 环境变量 |
| `logging.pattern.console` | config/logging.yml | 三服务 | 统一带 traceId 格式，末尾用 `%mask` 而非 `%msg` |
| `logging.level.*` | 各服务 application.yml | 各服务自留 | app/gateway/rdmp 级别不同，属模块专有，不抽取 |
| `management.*` / `agent.*` / 路由表 / profile | 各服务 application.yml | 各服务自留 | 单一模块专有配置 |
| `serverPort` / `LOG_FILE_BASE`（logback 属性） | 各服务 logback-spring.xml | app / rdmp | 默认端口 app=8081 / rdmp=8084；前缀 app=echannel-agent / rdmp=echannel-agent-rdmp |

## 日志脱敏口径（本轮新增）

| 项 | 规则 |
|---|---|
| 作用级别 | INFO / WARN / ERROR 脱敏；DEBUG / TRACE 原样输出（由 converter 按 ILoggingEvent 级别判断） |
| 身份证 | 18 位，保留前 3 后 2，中间 13 星：`640*************34` |
| 号码（手机） | 11 位，保留前 3 后 4：`138****5678` |
| 号码（座机） | `0951-12345678` 中间 4 位打星 |
| 带标签号码 | `电话/phone/tel=…` 保留前 3 后 4 |
| 姓名 | `姓名/name/联系人/客户/用户=张三丰` → 保留姓，其余打星：`张**` |
| 地址 | `地址/address=宁夏银川市金凤区…` → 保留前 6 字 + `****` |

## 高风险口径（逐条核对）

- [x] **相似实体区分**：不适用，无数据表。
- [x] **查询条件白名单**：不适用，无 HTTP 查询。
- [x] **格式口径**：logging.pattern.console 沿用带 traceId 格式，仅 `%msg`→`%mask`。
- [x] **脱敏字段**：四类（姓名/地址/号码/身份证）+ 级别开关，见上表。
- [x] **写入语义**：不适用（配置只读）。
- [x] **幂等与重试**：不适用。
- [x] **主键来源**：不适用。
- [x] **响应包装**：不适用。

## 未迁移能力

无。上一轮"6 文件全量迁移"已撤回，本轮仅抽取三类功能配置。

## 调用样例

各服务 application.yml 按需 import：
```yaml
spring:
  config:
    import:
      - classpath:config/logging.yml      # 三服务都用
      - classpath:config/redis.yml        # 仅 app
      - classpath:config/datasource.yml   # 仅 rdmp
```

app/rdmp 的 logback-spring.xml（薄壳，含落盘）：
```xml
<configuration>
    <springProperty scope="context" name="serverPort" source="server.port" defaultValue="8081"/>
    <property name="LOG_FILE_BASE" value="echannel-agent"/>
    <include resource="config/logback-common.xml"/>
</configuration>
```

gateway 的 logback-spring.xml（薄壳，仅控制台、不落盘）：
```xml
<configuration>
    <conversionRule conversionWord="mask" class="com.nxch.agent.config.log.MaskingMessageConverter"/>
    <appender name="CONSOLE" class="ch.qos.logback.core.ConsoleAppender">…%mask…</appender>
    <root level="INFO"><appender-ref ref="CONSOLE"/></root>
</configuration>
```
