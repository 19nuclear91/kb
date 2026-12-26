# 授权期限与周期复核运维说明

## 策略配置

生产配置由 `kb-app/src/main/resources/application.yml` 提供默认值，可通过以下环境变量调整：

| 环境变量 | 默认值 | 范围与用途 |
| --- | ---: | --- |
| `KB_AUTHORIZATION_REVIEW_MAXIMUM_GRANT_DAYS` | 365 天 | 允许下调至 1–365 天；不得超过 365 天硬上限 |
| `KB_AUTHORIZATION_REVIEW_DEFAULT_REVIEW_CYCLE_DAYS` | 365 天 | 新授权默认复核周期，只接受 90、180 或 365 天 |
| `KB_AUTHORIZATION_REVIEW_UPCOMING_WINDOW_DAYS` | 30 天 | 复核日或到期日进入“临近”状态的提前天数，允许配置为 0–365 天 |

配置校验在应用启动时执行。有限授权的到期时刻必须晚于提交时刻，且不超过最大授权期限；复核周期只能选择 90、180 或 365 天。有限授权的下次复核日不得晚于授权到期时刻。

## 时间和存量授权

授权有效性以 PostgreSQL `statement_timestamp()` 为准：到期时刻等于数据库当前时间时，授权已经失效。应用节点、浏览器和 Redis 中的时钟或缓存不参与有效性判定。复核逾期只代表尚未完成管理检查，不会自动撤销授权；确认复核也不会延长有限授权。

V52 迁移为既有空间 ACL、文档例外和用户角色绑定建立迁移事务时间后 180 天的首轮复核基线。既有 `expires_at` 保持为空，继续按永久授权处理，升级本身不得改变当前访问结果。以后设置、修改或清除期限必须由有权限的操作者明确提交。

成功的授权创建、过期重授和期限修改在业务事务中同时追加 `sys_authorization_review_event` 与既有 `sys_identity_audit` 摘要；复核事件表由数据库触发器禁止 UPDATE/DELETE。批量授权按实际变更的 ACL 行分别追加事件，并以操作域、请求标识、来源类型和来源 ID 防止同一来源重复记账。新的请求标识重复授予未到期条目时，接口仍记录幂等操作回执，但不追加授权变更事件；相同请求标识重放不重复写入。

复核清单查询协议、类别/状态筛选和当前资格边界见 [授权复核查询 API](authorization-review-api.md)。查询游标不替代权限：每次续页都重新计算当前空间管理范围，并按当前 `identity:role:read` 决定是否包含角色绑定。
复核 API 由 `kb-app` 执行读取/处理资格与目标域授权核验；命令还要求 `authorization:review:act`，角色绑定要求 `identity:role:read` 和 `identity:role:assign`，空间 manage 撤销要求 `space:grant-manage`。`kb-gateway` 通过既有 `/api/admin/**` 路由转发到 app，并继续执行会话过滤；网关不复制目标资源授权策略。成功和固定错误投影都使用 `Cache-Control: no-store`。
管理端固定路径为 `/admin/authorization-reviews`，仅在精确的 `authorization:review:read` 已确认后显示并读取。页面按授权类别和复核状态使用游标读取，分别显示授权有效性、到期时间和复核状态；确认或撤销还需 `authorization:review:act`，并由服务端再次核验目标域资格。响应迟到、身份切换、页面隐藏或失去读取资格时清理本地清单与游标；写入结果未知时只保留原请求标识供匹配重试或核对，不自动重发。
既有空间、文档和管理角色撤销会写入同一不可变事件源；只有当前可管理且曾纳入复核的记录才会显示撤销摘要。角色退出管理复核范围后，保留原绑定期限及事件历史，并在清单中标记为 `NOT_EVALUATED`。

## 授权查询覆盖清单

本地源码检查覆盖以下实际授权读取路径：

| 范围 | Mapper 来源 |
| --- | --- |
| 空间可见范围与共享文档访问 | `AuthorizationRules.xml`、`PermissionMapper.xml`、`DocumentMapper.xml`、`KnowledgeConflictMapper.xml` |
| 搜索、文档审核、评论及责任人资格 | `SearchMapper.xml`、`DocumentReviewEligibilityMapper.xml`、`DocumentReviewMapper.xml`、`DocumentCommentTargetMapper.xml`、`stewardship/StewardshipMapper.xml` |
| 健康扫描与通知目标 | `health/HealthScanMapper.xml`、`UserNotificationMapper.xml` |
| 答案卡维护、影响待办与重新分派 | `answercard/AnswerCardQueryMapper.xml`、`AnswerCardImpactQueryMapper.xml`、`AnswerCardImpactWorkMapper.xml` |
| 搬迁回执中的目标空间可见主体 | `DocumentRelocationMapper.listViewPrincipals` |

上述有效授权判断使用数据库时间。ACL 管理列表、撤销/搬迁清理、关系引用计数和授权诊断历史来源仍可读取过期行，因为这些查询用于管理历史或清理，不作为访问放行依据；诊断投影会分别标记有效和过期来源。

用户角色绑定只在 `expires_at` 为空或晚于数据库当前语句时间时参与角色 ID、角色 code 与功能权限并集。全局管理和生命周期保护下的应急管理不变量只接受 `expires_at IS NULL` 的永久绑定。身份管理角色列表保留过期绑定，供管理员查看和处理；它们不会因此继续提供功能权限。

身份管理员为显式管理范围的角色分配绑定时可选择 90、180 或 365 天复核周期，并可指定不超过服务端上限的到期时刻；普通角色不接受期限语义。对现有管理绑定的期限修改使用当前 revision 与新 requestId，保留 lastReviewedAt，不把复核日期延后；缩短到期时刻时 review_due_at 会限制在 expires_at 以内。永久绑定改为限时前，服务端在管理锁内验证最后常驻全局管理员和启用生命周期保护时的本地应急管理员仍然存在；定向并发替身测试覆盖拒绝路径，但真实 PostgreSQL 并发仍属于发布门槛。

上线前应确认所有旧 app 实例已排空，再执行支持 V52 的 app 迁移。真实 PostgreSQL 迁移、并发及多实例即时过期验证属于独立发布门槛；本地进程内测试不构成这些验证的结果。具体发布顺序、兼容矩阵和回退边界见[授权复核协调发布清单](authorization-review-rollout.md)。
