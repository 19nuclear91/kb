# Spec Delta

## ADDED Requirements

### Requirement: 授权复核导航必须按独立读取权限开放

管理区 SHALL 将 `/admin/authorization-reviews` 作为固定管理路径注册，仅在当前权限包含 `authorization:review:read` 时显示并读取；页面写动作还须分别核验 `authorization:review:act` 和目标域写权限。该入口不依赖全局空间目录、角色目录或文档目录。

#### Scenario: 只有授权复核读取权限
- **WHEN** 用户持有 `authorization:review:read` 而没有 `identity:user:read`、空间管理或审计读取资格
- **THEN** 仍可进入复核工作台并只读取服务端判定可见的复核对象

#### Scenario: 缺少复核读取权限
- **WHEN** 用户直接访问复核页但权限列表没有精确的 `authorization:review:read`
- **THEN** 显示无访问资格且不请求复核清单或详情

#### Scenario: 复核权限尚未确认
- **WHEN** 本人权限仍加载或权限服务返回故障
- **THEN** 页面不按旧权限开放，区分加载、拒绝和可重试故障

### Requirement: 授权复核路由必须安全返回并重新核验

固定复核路由 SHALL 可直接访问、刷新及作为站内登录返回路径。返回值 MUST 只允许精确页面路径，不得附带筛选、目标授权、主体、游标或决定载荷；返回后必须重新核对当前读取资格。

#### Scenario: 登录后返回复核页
- **WHEN** 用户未登录时访问固定复核路径并完成登录及必要改密
- **THEN** 进入页面后重新确认复核读取权限，再加载默认清单

#### Scenario: 带查询参数的返回地址
- **WHEN** 登录返回地址包含复核目标、筛选条件或外部 URL
- **THEN** 不把该地址作为合法复核返回路径，使用既有安全回退

#### Scenario: 后台恢复时撤权
- **WHEN** 页面从后台恢复且本人已失去复核读取资格
- **THEN** 清除当前数据、游标与详情，不继续加载或保留旧复核结论
