# 个人冲突检查 API

基础路径：`/api/knowledge-conflict-checks`。所有成功、失败及网关/认证提前响应均使用 `Cache-Control: no-store`。成功响应为 `R<T>`；失败响应的 `data.errorCode` 使用固定冲突检查错误码。接口仅处理本人当前可授权的资料，不接收用户 ID、权限或空间身份字段。

数据库 ID、版本 ID 和修订号在 JSON 中均使用十进制字符串，避免 JavaScript 精度损失；文档内版本序号 `versionNo` 使用整数。会话、主体启用状态和强制改密门禁沿用 app 现有认证流程。

## 可选资料

`GET /api/knowledge-conflict-checks/candidates?role=MAIN&keyword=&limit=20&cursor=`

- `role` 必填：`MAIN` 要求对文档有当前 `view/edit`；`REFERENCE` 要求对当前发布版本有 `view`。
- `keyword` 可选，按标题字面包含匹配，最多 100 个 Unicode 码点；`%`、`_` 和反斜线按普通字符查询。
- `limit` 范围 1–100，默认 20；`cursor` 使用服务端返回的不透明游标，且绑定本人、认证代次、角色和关键词。
- 候选支持跨空间，只返回当前确实发布的版本及其适用期声明；不列 `LEGACY_COMPAT`、候选审核版本或历史版本。
- 按当前权限过滤后分页。无可见候选返回空页，不返回隐藏资料数量。

成功 `data` 为 `{items, hasMore, nextCursor}`。每项包含 `documentId`、`title`、`spaceName`、`versionId`、`versionNo`、`applicabilityRevision`、`applicabilityKind`、`effectiveFrom`、`effectiveUntil`。

`GET /api/knowledge-conflict-checks/candidates/{documentId}/versions/{versionId}?role=MAIN|REFERENCE` 用于从知识健康雷达预填一个固定候选。它只在传入版本仍是该文档当前发布版本时返回资料和当前适用期修订；MAIN 按当前 `view/edit` 过滤，REFERENCE 按当前 `view` 过滤，密级也在服务端重核。若原候选已变为历史版本或当前不可访问，统一按资源不可访问处理，不自动替换为新版。此预填查询不要求健康扫描权限，也不代表检查创建已获准；创建仍会独立重核双方身份、当前版本、适用期修订、MAIN 的 view/edit 和 REFERENCE 的 view。

## 创建检查

`POST /api/knowledge-conflict-checks`

请求体最多 4 KiB；拒绝重复 JSON 键、未知字段、尾随内容、非字符串 ID、非规范十进制 ID、自比较、重复参考和超过五份参考。

```json
{
  "requestId": "40000000-0000-4000-8000-000000000001",
  "main": {
    "documentId": "1001",
    "versionId": "9007199254740993",
    "applicabilityRevision": "0"
  },
  "references": [
    {
      "documentId": "1002",
      "versionId": "2002",
      "applicabilityRevision": "4"
    }
  ]
}
```

创建要求主文档当前 `view/edit`、每个参考版本当前 `view`，并要求所有来源仍是请求绑定的当前已发布版本及适用期修订。`applicabilityRevision` 为 `0` 表示该版本无适用期声明行。受理成功返回 `{checkId, state, acceptedAt}`；该回执只说明请求已受理，不表示分析已完成。

每个参考产生且只产生一个主文档—参考比较对。相同 `requestId` 与相同完整载荷只返回原检查；相同标识但载荷不同返回 `IDEMPOTENCY_CONFLICT`。已清理请求的永久墓碑返回 `REQUEST_RETIRED`，不会重建检查或重新调用模型。受理时快照缺失、截断、空、无效或超限仍保留原来源和比较对，并把该对标记为无法检查；快照读取依赖故障则整个创建事务回滚。

## 原请求核对

`GET /api/knowledge-conflict-checks/commands/{requestId}`

仅返回当前有效的原发起人可核对的最小回执：`{requestId, operation, state, resultCode, completedAt}`。处于 `ACCEPTED` 时 `completedAt` 为空；已完成操作返回其回执时间。此入口不重放操作、不返回检查或文档内容；记录已到期、已清理、他人请求或不存在时统一返回 `REQUEST_NOT_FOUND`。

## 取消本人检查

`POST /api/knowledge-conflict-checks/{checkId}/cancel` 接受最多 1 KiB 的 `{"requestId":"UUID"}`，拒绝重复字段、未知字段及查询参数。

只要求当前有效身份与本人归属，资料阅读或编辑权限撤销后仍可取消。返回 `R<{requestId,checkId,state,finishedAt}>` 最小回执：`CANCELLED` 表示取消胜出；`COMPLETED/INCOMPLETE` 表示原检查已先结束。已完成比较对保持原事实，未发送对不再调用，迟到正文不会写入。重复原请求不重复修改；同一 UUID 不能绑定其他检查或操作。网络结果未知时可核对原命令。

## 本人历史与复核

`GET /api/knowledge-conflict-checks?limit=20&cursor=` 在本人当前主文档可读集合内分页；`GET /api/knowledge-conflict-checks/{checkId}` 返回当前可见比较对。汇总只统计这些比较对，不包含已撤权参考的占位或数量。每对的 `freshness` 为 `CURRENT/NEEDS_RECHECK/UNVERIFIABLE`，`canReview` 表示当前本人复核资格。旧版本或旧适用期结果可只读，原证据无法核验时不返回疑点及本人复核正文；依赖故障返回不可用。

`POST /api/knowledge-conflict-checks/{checkId}/findings/{findingId}/reviews` 接受 `{requestId,expectedRevision,decision,reason}`，请求体最多16 KiB。`expectedRevision` 是非负十进制字符串，首次为 `"0"`；`decision` 为 `CONFLICT/REASONABLE_DIFFERENCE/NEEDS_REVIEW`；原因须为1～2000个Unicode码点的非空纯文本。请求UUID绑定精确载荷，同预期修订的并发写入只有一个成功。重复请求仍核验当前授权及来源，成功返回原 `ReviewDetail`；来源变化、旧修订、载荷冲突分别返回固定409错误。

`GET` 同一 reviews 路径返回按修订号排序的本人历史，仍受当前双方阅读与原证据核验约束。复核不修改资料、发布结果或定期复审状态；通用审计不含复核原因或疑点正文。

## 内容到期及提前删除

`contentExpiresAt` 固定为整体执行终结后180天，执行中为空。到期后读取立即停止返回个人内容，即使后台清理尚未完成。自动清理不因结算待核对而延期，独立用量事实继续保留至结算核查完成。

`POST /api/knowledge-conflict-checks/{checkId}/content-deletion` 接受最多1 KiB的 `{requestId}`。有效原发起人可删除已终结且全部用量为 `SETTLED/NOT_REQUIRED` 的检查，不要求恢复资料阅读或编辑权限；活动执行返回 `CHECK_NOT_TERMINAL`，待结算返回 `SETTLEMENT_PENDING`。删除原子清除来源、证据、疑点、复核及活动命令回执，并写入原创建UUID与删除UUID的永久单向摘要墓碑。

删除返回 `CommandReceipt` 的 `CONTENT_ERASED`。原删除UUID可通过命令核对端点确认清理事实；墓碑无账户、文档、检查关联或正文，核对只返回请求UUID、操作类型、清理状态及时间，不恢复个人记录。旧创建UUID被永久拒绝复用。此机制不提供内容恢复。

## 固定错误

| HTTP | 常见固定错误码 |
|---|---|
| 400 | `VALIDATION_FAILED`、`SELF_REFERENCE`、`DUPLICATE_REFERENCE`、`REFERENCE_LIMIT_EXCEEDED` |
| 401 | `IDENTITY_INVALID` |
| 403 / 404 | `FORBIDDEN_OR_NOT_FOUND`，避免泄露不可读资源是否存在 |
| 409 | `SOURCE_CHANGED`、`NO_PUBLISHED_VERSION`、`SOURCE_UNAVAILABLE`、`IDEMPOTENCY_CONFLICT`、`REQUEST_RETIRED` |
| 413 | `VALIDATION_FAILED` |
| 503 | `FEATURE_DISABLED`、`DEPENDENCY_UNAVAILABLE` |

错误消息、日志和响应不包含资料正文、标题、模型内容、复核原因或底层依赖异常。
