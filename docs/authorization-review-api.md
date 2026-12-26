# 授权复核查询 API

## 接口

`GET /api/admin/authorization-reviews` 返回有界 `R<QueryPage<AuthorizationReviewItem>>`，响应设置 `Cache-Control: no-store`，不返回总数。清单覆盖空间 ACL、文档例外和按功能权限目录标记纳入管理范围的用户—角色绑定。

| 参数 | 取值 | 说明 |
| --- | --- | --- |
| `type` | `SPACE_ACL`、`DOCUMENT_ACL`、`USER_ROLE` | 可选；省略时合并当前有资格的类别 |
| `status` | `PENDING`、`UPCOMING_REVIEW`、`REVIEW_DUE`、`CONFIRMED`、`NOT_EVALUATED`、`EXPIRED`、`REVOKED` | 可选状态筛选 |
| `limit` | 1–100 | 默认 20 |
| `cursor` | 不透明字符串 | 当前身份、类别/状态条件绑定的续页游标 |

清单读取要求 `authorization:review:read`。空间与文档条目还须属于操作者当前可管理范围（空间 manage、`space:manage-all` 或文档当前所属空间的管理范围）；文档搬迁、删除及管理权限变化会在后续请求重新判定。显式请求 `type=USER_ROLE` 时另需 `identity:role:read`；省略 `type` 时，若缺少角色读取资格，查询只包含有资格的空间和文档类别，不暴露角色绑定。

## 复核命令

以下三个 POST 接口均要求 `authorization:review:act`、正数 `expectedRevision`、`X-Request-Id`（1–128 个非控制字符）及 JSON 请求体。所有返回均为 `R<AuthorizationReviewCommandResult>`，设置 `Cache-Control: no-store`。

| 接口 | 附加要求 | 行为 |
| --- | --- | --- |
| `POST /api/admin/authorization-reviews/{type}/{grantId}/confirm` | 当前授权域管理资格；管理角色绑定另需 `identity:role:read`、`identity:role:assign` | 确认当前授权仍有需要；`reviewCycleDays` 可省略，省略时使用服务端默认周期。更新复核人、复核时间、复核日和修订，不改变 `expiresAt`。 |
| `POST /api/admin/authorization-reviews/{type}/{grantId}/review-cycle` | 与确认相同 | `reviewCycleDays` 必须为 90、180 或 365。只调整下次复核日和修订，不更新最近复核时间，也不改变授权到期时间。 |
| `POST /api/admin/authorization-reviews/{type}/{grantId}/revoke` | 当前授权域写资格；空间 manage 另需 `space:grant-manage`；角色绑定另需 `identity:role:read`、`identity:role:assign` 和常驻管理员保护 | 只撤销指定授权来源；撤销角色绑定时仍检查最后管理员与应急管理员约束。请求必须省略 `reviewCycleDays`。 |

`type` 只接受 `SPACE_ACL`、`DOCUMENT_ACL`、`USER_ROLE`。操作者和授权目标权限在每次命令执行时重新核验。重放必须保持相同操作者、类别、授权 ID、动作、修订、周期载荷与请求标识；其他用途的请求标识返回冲突。已到期授权不能确认或调整周期恢复，必须由对应授权域新建授权。

回执包含授权类别、来源 ID、动作、请求修订、结果修订、可用的最小目标标识、到期时间、复核日、授权状态和复核状态。撤销回执不包含已删除行的期限字段。所有错误也使用 `no-store` 和固定消息；错误响应不会回显目标名称、请求正文或内部异常。常见状态为 400 参数无效、401 登录失效、403 资格不足、404 目标不存在/当前不可管理、409 修订或幂等冲突、503 授权事实依赖不可用。

## 摘要与状态

每项只返回授权类型、稳定授权 ID、修订、必要的空间/文档/用户/角色 ID、ACL 主体类型/ID与权限位、期限、复核日期及状态。不会返回空间名、文档标题、主体名称、角色成员或隐藏条目数。用户角色绑定使用 `grant_id` 作为授权来源 ID。

`authorizationStatus` 单独表示 `ACTIVE`、`EXPIRED` 或 `REVOKED`；`reviewStatus` 表示 `PENDING`、`UPCOMING_REVIEW`、`REVIEW_DUE`、`CONFIRMED` 或 `NOT_EVALUATED`。角色当前退出管理复核范围时保留其绑定历史，并返回 `NOT_EVALUATED`；这不代表角色绑定已撤销。有效与否、复核是否逾期分别按数据库 `statement_timestamp()` 计算；复核逾期不会使仍有效的授权自动失效。未撤销且仍在管理复核范围时，复核日或到期日在 30 天窗口内会显示 `UPCOMING_REVIEW`。

`status=EXPIRED`、`REVOKED` 筛选授权状态；其他可选值筛选复核状态。一个条目可同时是授权已到期且复核已逾期，响应会分别呈现两项事实。

## 游标与错误

游标按授权 grant ID 与来源类别稳定排序，并绑定当前操作者及类别/状态筛选。游标不携带授权能力；每一页都重新读取当前空间管理范围和角色读取资格。管理范围收缩后，后续结果不会再包含失去管理资格的资源；显式读取角色绑定但缺少 `identity:role:read` 返回 403。

参数或游标无效返回 400；缺少读取资格返回 403；授权事实或数据库查询不可用返回固定 503。查询结果不含隐藏总数，也不以空页掩盖依赖故障。
