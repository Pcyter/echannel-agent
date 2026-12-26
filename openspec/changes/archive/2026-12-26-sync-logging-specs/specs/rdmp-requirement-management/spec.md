# Spec Delta

## ADDED Requirements

### Requirement: 编辑需求须校验字典编码

系统 SHALL 在编辑需求时对**发生变更**的 `type` 与 `priority` 执行字典编码校验：变更后的值 MUST 命中对应字典类型下启用中的字典项，否则 SHALL 返回错误码 1006，且 MUST NOT 落库、MUST NOT 写字段级 `UPDATE` 历史。未发生变更的字段 MUST NOT 触发该校验，以免字典项停用后阻断对存量需求的正常编辑。

#### Scenario: 编辑为非法类型被拒

- **WHEN** 编辑请求把 `type` 改为 `REQ_TYPE` 下不存在或已停用的编码
- **THEN** 接口返回错误码 1006，需求的类型与 `version` 均不变，不新增 `UPDATE` 历史

#### Scenario: 停用项不阻断无关字段编辑

- **GIVEN** 某需求当前的 `type` 对应字典项已被停用
- **WHEN** 仅修改该需求的标题
- **THEN** 编辑成功返回成功码 0，不因存量类型已停用而返回 1006

#### Scenario: 合法变更写入并留痕

- **WHEN** 编辑请求把 `type` 改为 `REQ_TYPE` 下启用中的编码
- **THEN** 编辑成功，`version` 递增，历史新增一条字段为 `type` 的 `UPDATE` 记录
