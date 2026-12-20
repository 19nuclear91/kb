# 标准答案依据变化查询 API

本文说明标准答案卡依据变化查询的接口边界。所有身份从已验证会话取得，所有成功与失败响应均应带 `Cache-Control: no-store`；成功响应使用 `R<T>` 和 `X-Answer-Card-Version: 1`。所有 ID 均以规范正十进制字符串传递，避免 JavaScript 大整数精度损失。

> **验证范围：** 六个只读接口已通过进程内测试。V50 尚未执行，真实数据库行为、联调及部署待验证。详见[离线验证记录](../openspec/changes/archive/2026-12-20-document-change-impact-assistant/verification.md)。

## 共同约定

- 页面大小 `limit` 默认为 20，允许 1–100；游标绑定主体、目标、视图、筛选项及页面大小。更换其中任何一项都要从首页重新查询。清单按 `taskId` 倒序；每一页都重新核对权限。
- 重复、未知或格式错误的查询参数返回 400；未登录为 401；缺少功能资格为 403；目标不可访问统一为 404；授权或业务事实无法可靠核对时为 503。
- 不返回卡片正文、答案、审核意见、日期更正原因或隐藏项目数量。待办详情中的问题文本和来源标题仅在当前卡片空间及全部固定来源均可读时提供。
- `PENDING`、`EDITING`、`IN_REVIEW`、`BLOCKED`、`COMPLETED` 分别表示待复核、修订中、审核中、受阻和已完成。查看、标记通知已读或周期确认不能完成待办。
- 固定待办详情的 `reviewSourceChanged` 为布尔值。当前用户可读的冻结轮次任一依据换版或日期修订变化时为 `true`，包括本次影响前已冻结的旧轮次；`false` 不代表可批准。过时轮次须按原权限驳回或撤回后重新核对。
- 文档反查每项的 `matchedChangeTypes` 只列所选版本命中的 `PUBLICATION`（换版）、`APPLICABILITY`（日期更正）或 `INITIALIZATION`（历史初始化）。例如 V1 连续换为 V2、V3 时，查询 V2 命中换版，核对目标仍可为 V3。本人清单的该字段为空数组。`sources[].changeTypes` 汇总该来源在此待办中的全部变化类型。
- `sources[]` 包含原发布修订的全部固定依据。未变化的依据 `changeCount` 为 0、`changeTypes` 为空数组、首末影响时间为空。`originalDates` 与 `targetDates` 分别说明原绑定和核对目标的日期声明，均含 `effectiveFrom`、`untilKind`、`effectiveUntil`。日期为 `YYYY-MM-DD`，按北京时间含首尾日；`UNDECLARED` 为未声明截止日，`OPEN_ENDED` 为明确长期有效，只有 `DATE` 填写截止日。适用期修订号允许字符串 `"0"`。

## 端点

### `GET /api/answer-cards/impacts/documents/{documentId}/versions/{versionId}`

按固定文档版本反查命中该版本的待办。需要答案卡维护或审核功能资格，以及选定文档版本的当前读取资格；列表、计数在截取前核对卡片空间和原修订全部来源。

查询参数：`status`（可选，五种状态之一）、`limit`、`cursor`。

响应数据包含目标 `documentId`、`versionId`、`coverage`（`PENDING` 或 `COMPLETE`）、`statusCounts`、待办页和业务日期。计数是当前授权可见的待办数，按待办去重。同一待办命中同一版本多次仍计一次。覆盖未完成时不得据空结果推断没有影响。

### `GET /api/answer-cards/impacts/mine`

本人清单默认只列未完成事项。可用 `spaceId`、`status`、`limit` 和 `cursor` 筛选。显式请求 `COMPLETED` 时按结案责任人归属；活动待办按当前责任人归属。需要 `answer:card:write`、卡片空间 `view/edit` 以及全部相关依据的当前读取资格。仅有审核资格者不能读取本人清单。

### `GET /api/answer-cards/impacts/tasks/{taskId}`

无查询参数。需要卡片空间 `view`，以及维护功能配合 `edit`，或审核功能配合 `review`。原修订、核对目标和已结案的解决修订都须通过来源授权。待办标识不存在与不可访问统一返回 404。

- `originalRevisionId` 固定受影响的原发布修订，`createdAt` 是实际建单时间。`responsible` 含 `userId`、`displayName`，活动项为当前责任人，未指定时为空；结案后固定为当时责任人。
- 受阻时 `blocker` 为 `NEEDS_REASSIGN`（需改派）、`ARCHIVED`（空间归档）或 `NO_SOURCE`（当前候选没有可用依据）。`NO_SOURCE` 保留合格责任人的待办和提醒资格。
- 仅已完成项返回非空的 `completedRevisionId`、`completedRoundNo`、`completedAt` 和 `completedAvailability`。最后一项表示批准修订当前能否展示：`AVAILABLE` 可展示、`NOT_YET_EFFECTIVE` 尚未生效、`EXPIRED` 已过期、`SOURCE_CHANGED` 依据又有变化、`HISTORICAL` 已被其他修订取代。结案来源对照仍固定在批准时，后续换版或日期更正不会改写它。

### `GET /api/answer-cards/impacts/tasks/{taskId}/changes`

此接口和 `/history` 只接受 `limit`、`cursor`。两者的 `data` 均含 `taskId`、`items`、`hasMore`、`nextCursor`、`asOfDate`。客户端须核对该页 `taskId` 与请求目标一致，不能混用两类游标。

来源变化区分实际发生时间 `eventAt` 和系统登记时间 `recordedAt`。初始化记录在前，其后按来源提交位置和记录 ID 排序。换版的 `baseVersionId` 是原绑定版本，`targetVersionId` 是该次发布版本。日期更正的 `baseVersionId` 为空，`targetVersionId` 指向实际更正版本，适用期修订号按前后值返回。可见数据不包含结案快照或日期更正原因。

### `GET /api/answer-cards/impacts/tasks/{taskId}/history`

按 `historyId` 倒序读取固定处理摘要，分列 `occurredAt` 与 `recordedAt`。按每项关联修订单独检查来源权限，不返回审核意见、隐藏记录数量或占位符。

### `GET /api/answer-cards/impacts/initialization`

无查询参数。仅 `operations:reports:read` 可用，返回初始化阶段、已核对数、尚未解决失败总数、按 `DISCOVERY_FAILED`、`CARD_CHECK_FAILED`、`SUMMARY_FAILED` 分类的安全计数及最近进展时间；不提供分界位置、扫描上限、资源游标、失败资源或下钻参数。无可靠进度记录或计数不一致时应返回 503，不能返回虚假零值。

```json
{
  "code": 200,
  "message": "ok",
  "data": {
    "phase": "SCANNING",
    "checkedCount": "120",
    "unresolvedFailures": "2",
    "failureCounts": {
      "DISCOVERY_FAILED": "0",
      "CARD_CHECK_FAILED": "2",
      "SUMMARY_FAILED": "0"
    },
    "progressedAt": "2026-12-20T10:30:00+08:00"
  }
}
```

## 响应示例

以下仅展示协议形状，数据为虚构示例，不代表后台分析已完成：

```json
{
  "code": 200,
  "message": "ok",
  "data": {
    "documentId": "31",
    "versionId": "33",
    "coverage": "PENDING",
    "statusCounts": {
      "PENDING": "0",
      "EDITING": "0",
      "IN_REVIEW": "0",
      "BLOCKED": "0",
      "COMPLETED": "0"
    },
    "items": [],
    "hasMore": false,
    "nextCursor": null,
    "asOfDate": "2026-12-19"
  }
}
```

原答案卡浏览、工作区、审核和责任人接口保持既有响应协议。变更详情跳转复用原工作区与固定文档版本页面；本接口不会替代独立审核或来源授权。
