# Spec Delta

## MODIFIED Requirements

### Requirement: 构造器注入由 Lombok 生成

依赖构造器 SHALL 由 Lombok 生成：字段声明为 `private final`，类上标 `@RequiredArgsConstructor`，MUST NOT 再写逐字段赋值块。同一声明存在多个构造器时，MUST 只在容器注入的那个构造器上保留 `@Autowired`。构造器体 MUST NOT `new` 协作者或默认实现。生成构造器的参数顺序即 final 字段声明顺序。

#### Scenario: 单构造器组件

- **WHEN** 新增或改造一个只有一个依赖构造器的 Spring 组件
- **THEN** 该类标 `@RequiredArgsConstructor`、字段为 `private final`、无手写赋值块、无 `@Autowired`（Spring 4.3 起单构造器自动注入）

#### Scenario: 多构造器共存

- **WHEN** 类同时保留容器注入构造器与单测重载构造器
- **THEN** `@Autowired` 只标在保留的生产构造器上，容器启动不出现 "No default constructor found"；MUST NOT 把 `@Autowired` 挂到 Lombok 生成的全字段构造器上（那会要求容器注入 `LongSupplier`、`boolean`、`Executor`、`Function` 等非 bean 参数）

#### Scenario: 构造器内实例化协作者

- **WHEN** 评审发现构造体里 `new` 了一个协作者或默认实现
- **THEN** 判为缺陷并要求改为容器注入：默认实现由容器给出，需要非空保证时把该字段标 `@NonNull`，MUST NOT 保留 `x == null ? new X() : x` 式回退；容器确实没有该 bean 时按"例外需留痕"处理，不得静默保留

#### Scenario: 例外需留痕

- **WHEN** 构造参数是 `@Value` 标量，或构造器含归一化、HTTP 客户端构建、工具注册等副作用
- **THEN** 允许保留手写构造器，但 MUST 在类注释或变更的例外清单里写明原因，且不得残留可被生成的纯赋值块。本项目既有例外：`A2aTaskStore` 的 `@Value` 标量入口，`A2aTaskStore` 的建目录副作用

#### Scenario: 参数顺序错位

- **WHEN** 字段声明顺序与既有构造器参数顺序不一致
- **THEN** 必须先调整字段顺序使其一致再替换，MUST NOT 依赖同类型参数的相对位置，避免调用点静默错位
