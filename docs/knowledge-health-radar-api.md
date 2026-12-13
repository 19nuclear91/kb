# 知识健康雷达 API

`GET /api/admin/spaces/{spaceId}/health-radar` 读取一个未归档空间的活动文档维护诊断。要求当前有效身份、完成必需改密、精确的 `knowledge:health:read` 和目标空间 manage 或 `space:manage-all`。

`GET /api/admin/spaces/{spaceId}/health-insights` 是独立洞察资源，使用相同的当前身份、`knowledge:health:read` 和目标空间管理资格；不接受查询参数。它不改变现有 V1 六类雷达响应，成功、拒绝和网关提前响应均 `Cache-Control: no-store`。

## 查询

| 参数 | 约定 |
|---|---|
| spaceId | 路径中的正整数，最大 9223372036854775807 |
| signal | 默认 ALL，或下表任一信号代码 |
| limit | 默认 20，范围 1–100 |
| cursor | 服务端返回的下一页游标，最长 2048 字符 |

未知、重复、空值或非法参数拒绝为 400。游标绑定用户、空间、信号、页大小、协议版本和业务日期；不支持跨空间批量、客户端日期、任意排序或导出。

| 信号 | counts 字段 | 含义 |
|---|---|---|
| STEWARD_UNASSIGNED | stewardUnassigned | 未指定责任人 |
| STEWARD_NEEDS_REASSIGN | stewardNeedsReassign | 当前责任人不合格，需要重新指定 |
| REVIEW_OVERDUE | reviewOverdue | 当前合格责任人的复审到期日已过 |
| REVIEW_DUE_SOON | reviewDueSoon | 复审在未来 30 天内到期，含当天 |
| APPLICABILITY_EXPIRED | applicabilityExpired | 当前可读发布版本截止日已过 |
| APPLICABILITY_EXPIRING_SOON | applicabilityExpiringSoon | 当前可读发布版本截止日在 30 天内，含当天 |

前四类沿用既有状态优先级，最多命中一个；后两类最多命中一个。未指定或需改派不能再凭旧日期重复计为复审逾期。未来生效、未声明、长期有效沿用既有适用期规则，不生成额外问题。

## 响应

成功使用 `R<KnowledgeHealthRadarVo>`，即 `{code:200,message:"ok",data:{...}}`。data 固定包含：

- `definitionVersion`：KNOWLEDGE_HEALTH_V1。
- `spaceId`、`asOf`、`asOfDate`、`dayTimeZone`：目标空间、数据库统计时间、对应业务日期及部署固定地区时区。
- `signal`、`limit`：本次清单条件。
- `counts`：上表六个固定字段；`affectedDocumentCount` 为命中任一可见信号的文档并集。
- `items`、`hasMore`、`nextCursor`：当前页、是否还有下一页、下一页游标或 null。

所有身份 ID 和计数都是精确十进制字符串。汇总始终覆盖本次完整诊断范围，不受清单筛选和游标影响；同文档双信号各计一次，但并集只计一份文档。清单按文档 ID 升序，先按当前授权及信号过滤再分页。

每项形状为：

```json
{
  "documentId": "123",
  "signals": ["REVIEW_OVERDUE", "APPLICABILITY_EXPIRED"],
  "stewardship": {
    "state": "OVERDUE",
    "responsible": {"userId": "7", "displayName": "资料负责人"},
    "dueDate": "2026-11-01"
  },
  "applicability": {
    "versionId": "456",
    "state": "EXPIRED",
    "effectiveFrom": null,
    "effectiveUntil": "2026-11-26"
  }
}
```

责任人未指定时 responsible 为 null；dueDate 可空或保留取消前的日期。只有命中可见适用期信号时才返回 applicability；其他情况统一为 null，不区分不可读、无当前版本或没有日期信号。清单不含标题、正文、不合格原因、账号详情或隐藏数量。

## 时间与错误

asOf 是一次数据库时间，状态以同次业务日期计算，默认 Asia/Shanghai；到期当天属于即将到期，次日才逾期。统计和当前页共享只读 REPEATABLE_READ 快照及 6 秒完整读取预算。下一页是新的当前快照，不冻结旧权限和发布版本。

| HTTP | 含义 |
|---|---|
| 400 | 路径、查询或游标不合法 |
| 401 | 登录或认证代次无效 |
| 403 | 身份不可用、改密或功能资格未满足 |
| 404 | 空间不存在或不可管理 |
| 409 | `X-Kb-Health-Error: SPACE_ARCHIVED`：空间归档；`RADAR_DATE_CHANGED`：从首页重新查询 |
| 503 | 依赖、必要授权事实、完整结果或预算不可确认 |

错误使用既有失败包装，详细冲突只通过固定 `X-Kb-Health-Error` 原因头表达。所有成功、拒绝及网关提前响应均 no-store。失败不提供部分汇总、历史缓存或虚假零，也不回显底层异常。

协议内目标 404 带 `X-Kb-Health-Error: NOT_FOUND`，页面据此重新核对资格。旧端点缺失的无该原因头 404、405 在页面显示服务不可用，不自动重试或回退旧接口。页面核对统计时间的原始日历日期和时分秒，拒绝浏览器会自动归一化的非法时间。

## 单空间洞察

洞察成功使用 `R<KnowledgeHealthInsightsVo>`，响应包含 `definitionVersion=KNOWLEDGE_HEALTH_INSIGHTS_V1`、空间 ID、数据库 `asOf`、业务日期与时区、连续90日主题窗口、全局 `topicCatalogRevision`、评分以及主题聚合。主题窗口为 `asOfDate - 89` 至 `asOfDate`，首尾均包含；时间锚点、目录修订、评分计数和主题聚合在一个只读 REPEATABLE_READ 快照内读取。

评分状态为 `AVAILABLE` 或 `NO_EVALUABLE_SIGNAL`。有评分时 `value` 为0至100的一位小数；没有任何可评估维度时为 null。`applicabilityCoverage` 只返回 `BROAD`（评估范围不少于80%）、`PARTIAL`（不少于50%且低于80%）或 `LIMITED`（低于50%）；活动文档为零时该字段为 null。评分说明各维度是否参与；响应不返回活动文档数、适用期精确覆盖比例、不可读资料数或责任人明细。

`topics` 仅含当前空间、明确绑定范围内按当前主主题归类的达标聚合。窗口排除 `WITHDRAWN`，包含 `RESOLVED` 与 `CLOSED` 的历史需求；未分类问题不计入。至少三位不同提问者的主题才返回主题 ID/当前名称/启用状态、问题总数和未结束数。接口不返回提问者身份、问题 ID、描述、说明、方案或隐藏主题占位；停用主题若仍有当前分类会继续出现在聚合中。目录修订是主题目录写入的全局修订，首次创建/改名/启停恰好递增，分类变更和匹配重放不递增。

洞察错误沿用雷达的固定失败语义：400 输入无效、401 会话无效、403 缺少当前资格、404 空间不存在或不可管理、409 空间归档、503 时间/授权/聚合完整性不可确认。失败响应不返回部分评分、零值替代或底层异常，均不缓存。六类雷达和洞察由不同资源加载，洞察失败不会改变六类雷达 V1 的事实或响应。

## 有界扫描与固定版本候选

扫描需同时具备 `knowledge:health:read`、独立的 `knowledge:health:scan` 和目标空间管理资格。其他具备雷达读取及空间管理资格的管理员可查看同空间状态和本人当前可读的候选，无需是发起人，也不要求扫描启动权限。

| 方法与路径 | 用途 | 参数约定 |
|---|---|---|
| `POST /api/admin/spaces/{spaceId}/health-scans` | 显式受理一次异步扫描 | `X-Request-Id` 必填 UUID；无请求体或查询参数 |
| `GET /api/admin/spaces/{spaceId}/health-scans` | 读取最近尝试与最近完整成功任务 | 无查询参数 |
| `GET /api/admin/spaces/{spaceId}/health-scans/current/candidates` | 读取最近成功结果中当前可读的候选 | 无查询参数 |

创建回执为 `R<HealthScanStatusVo>`，HTTP 201 表示首次受理，HTTP 200 表示相同请求 ID 的幂等回执。状态为 `QUEUED`、`RUNNING`、`SUCCEEDED`、`FAILED` 或 `CANCELLED`。每个空间最多一个活动任务；阈值、来源与容量由服务端固定配置，不接收客户端来源列表、阈值、profile 或 epoch。任务受理只返回状态，不同步等待扫描完成。

状态响应 `R<HealthScanOverviewVo>` 同时提供 `latestAttempt` 和 `latestSuccessfulScan`：最新任务失败或运行时，成功结果指针仍指向最近一次完整成功扫描；从未成功时成功结果为 null。候选响应 `R<HealthScanCandidatesVo>` 以 `available=false` 表示从未有成功结果，以 `available=true` 且空 `candidates` 表示当前没有可展示的候选。候选只包含文档 ID、固定版本 ID、当前授权标题和是否已过期，不含正文、相似度或隐藏候选数量。

每个候选对的左右固定版本都按读取时的当前 `view`、空间可见性、发布资格及密级重新核验；任一侧不可读时整对隐藏。已被新版本替代的历史版本不会静默切换到新版；只有该历史版本本身仍满足当前阅读授权时才可能显示，并标记 `stale=true`。发布后撤权立即使相应候选或整对不可见。两种 GET 和 POST 的成功响应均 `Cache-Control: no-store`；拒绝与依赖错误沿用 400/401/403/404/409/503 固定失败语义，不返回来源数量或底层异常。

迁移、真实 SQL、事务隔离、执行计划、性能与浏览器联调均未验证；本期仅安排独立离线组件验证。发布与回退见[运维说明](knowledge-health-radar-operations.md)。
