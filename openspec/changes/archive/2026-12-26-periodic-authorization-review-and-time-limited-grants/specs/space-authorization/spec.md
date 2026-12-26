# Spec Delta

## ADDED Requirements

### Requirement: 空间 ACL 必须支持显式期限并按期限即时生效

空间单条及批量 ACL 授予 SHALL 接受可选 `expiresAt`，同一批次的全部条目使用同一到期时间。到期时间和有效性按数据库时间判定；未设置时保持永久语义。manage 仍须 `space:grant-manage`，期限字段不得改变主体、权限位或密级。

#### Scenario: 批量授予设置共同期限
- **WHEN** 操作者向多个主体批量授予权限并指定同一 `expiresAt`
- **THEN** 全部新授权使用该期限，已存在授权不被静默改期

#### Scenario: manage 限时授予资格
- **WHEN** 操作者请求限时授予空间 manage 但没有 `space:grant-manage`
- **THEN** 整个写入被拒绝，其他条目也不发生变化

#### Scenario: 到期后空间仍有其他来源
- **WHEN** 一条空间 ACL 到期而主体还有角色或部门来源的同权限 ACL
- **THEN** 到期行不再命中，剩余来源仍按原并集语义生效

### Requirement: 文档例外 ACL 必须支持限时授予

文档例外授予 SHALL 接受可选 `expiresAt`，并沿用文档当前所属空间的管理资格、主体候选及 view、download、edit、comment 白名单。期限不得使例外变成 deny、manage 或 review；搬迁仍清理全部原例外。

#### Scenario: 限时文档例外
- **WHEN** 合格空间管理员为一份文档授予带到期时间的 view 例外
- **THEN** 该例外只在期限内对该文档生效，不影响空间内其他文档

#### Scenario: 文档例外权限位越界
- **WHEN** 请求以期限字段尝试授予 manage 或 review
- **THEN** 服务端按既有权限白名单拒绝请求，不写入授权或审计

#### Scenario: 例外授权到期
- **WHEN** 文档例外到期且主体仍有空间授权
- **THEN** 例外来源失效，空间授权仍独立参与后续判定

### Requirement: 授权管理投影必须呈现期限和复核状态

空间 ACL 和文档例外的受保护管理投影 SHALL 对每条返回的授权说明 `expiresAt`（永久时为空）、复核到期日及授权有效状态。该投影只在当前资源管理范围内返回，不因复核读取权限而绕过资源资格。

#### Scenario: 管理者查看已到期授权
- **WHEN** 当前资源管理员读取包含已过期的 ACL 记录
- **THEN** 可识别该记录已到期且不再有效，不把它表示为当前授权

#### Scenario: 失去资源管理资格
- **WHEN** 操作者失去目标空间或文档所属空间的管理资格后重用旧接口/游标
- **THEN** 不再返回授权投影或复核信息，按现有安全拒绝语义处理
