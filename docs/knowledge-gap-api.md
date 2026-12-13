# 知识问题单 API

## 交付范围

问题读写、最小候选、固定资料投影、双来源通知、页面、网关及配置已接入，离线验证已完成。示例仅说明合同，不执行文档内容断言。验证仅为离线业务/事务代理、仓储/transport 替身、模拟 DOM、代码/配置检查及构建，不代表迁移、数据库锁/回滚或部署已验证；发布与兼容回退见 [协调发布清单](knowledge-gap-rollout.md)。

2026-11-14 已同步七份主规格并完成[变更归档](../openspec/changes/archive/2026-11-14-knowledge-gap-feedback-loop/)。行为合同以[知识问题主规格](../openspec/specs/knowledge-gaps/spec.md)及相关权限、页面、通知主规格为准；实际命令与离线结果保留在[归档验证记录](../openspec/changes/archive/2026-11-14-knowledge-gap-feedback-loop/verification.md)，归档不代表上线验收。

当前仓库另包含 `knowledge-health-radar-insights` 扩展：V49 为问题单增加可选空间/文档固定范围、人工主主题和分类历史，并提供全局主题目录修订供单空间主题洞察读取。V49 尚未在真实数据库执行，接口与上线协调细节见[问题运维](knowledge-gap-operations.md)、[协调发布](knowledge-gap-rollout.md)和[健康雷达 API](knowledge-health-radar-api.md)。

## 身份、分享与请求绑定

- 操作者和提问者归属只取当前有效会话；停用、主部门无效、强制改密时拒绝。只分享用户明确确认的描述，不接受原答案、会话/轮次/搜索 ID、引用正文或客户端归属。
- 当前问题可读范围为原提问者、仍有 `knowledge:gap:handle` 的当前负责人及独立 `knowledge:gap:read` 受理人员。分派和关闭另需 `knowledge:gap:assign` / `knowledge:gap:close`，写资格不授予全局读取。
- 修改请求必须有一个 `X-Request-Id`，长度 1–128 个非控制 Unicode code point。绑定当前人、动作、目标、预期版本及规范化载荷。非创建请求使用非负整数 `expectedVersion`；方案确认/拒绝额外绑定当前 `solutionId`。
- 除后续列表和历史合同明确允许的参数外，不接受 URL 查询参数。正文至多 64 KiB，拒绝重复/未知字段、尾随 JSON、非整数身份/版本、损坏 Unicode 和 NUL。文本去首尾空白后计 code point，不截断。
- 修改在 5 秒短事务内完成，Mapper 语句 3 秒、锁等待 1 秒；统一命令绑定 → 创建额度锁（仅 create）→ 问题锁。状态、共享 entry、无正文 event、固定收件人意图、回执一起提交。源事务不等待模型、上传或通知派生。

## 写入口

下表均为 POST，正文类型 `application/json`，成功使用 `R<T>`。所有响应与提前拒绝均应为 `Cache-Control: no-store`。

| 路径 | 正文字段 | 当前资格/状态 |
| --- | --- | --- |
| `/api/knowledge-gaps` | category、description、source、shareAcknowledged、可选 spaceId/documentId | 有效用户明确分享；可选绑定本人当前可读且未归档的空间及同空间当前可读文档；本人非终态问题少于 100 |
| `/api/admin/knowledge-gaps/{gapId}/assign` | expectedVersion、assigneeUserId | assign + 当前访问；任一非终态；重新核验合格负责人 |
| `/api/knowledge-gaps/{gapId}/notes` | expectedVersion、text | 提问者、当前合格负责人或 assign + 当前访问；非终态 |
| `/api/knowledge-gaps/{gapId}/return` | expectedVersion、reason | 当前合格负责人；处理中/待确认 |
| `/api/knowledge-gaps/{gapId}/solutions` | expectedVersion、text、可选 documentId/versionId | 当前合格负责人；处理中 |
| `/api/knowledge-gaps/{gapId}/confirm` | expectedVersion、solutionId | 仅原提问者；当前待确认方案 |
| `/api/knowledge-gaps/{gapId}/reject-solution` | expectedVersion、solutionId、reason | 仅原提问者；当前待确认方案 |
| `/api/knowledge-gaps/{gapId}/withdraw` | expectedVersion、reason | 仅原提问者；任一非终态 |
| `/api/admin/knowledge-gaps/{gapId}/close` | expectedVersion、reason | close + 当前访问；任一非终态 |

category 为 `MISSING_KNOWLEDGE`、`INACCURATE`、`OUTDATED` 或 `OTHER`；source 为 `MANUAL`、`SEARCH` 或 `CONVERSATION`，只代表提交入口，不证明故障原因。description 和方案 text 长度 1–4000；补充 text 和所有 reason 长度 1–2000。`shareAcknowledged` 必须为 true，服务端保存同意版本 `GAP_SHARE_V1`。

创建范围字段：

| 字段 | 必填 | 含义与约束 |
| --- | --- | --- |
| `spaceId` | 否 | 提问者主动选择的空间精确整数 ID；必须当前可读且未归档。缺省时问题保持未绑定。 |
| `documentId` | 否 | 可选上下文文档精确整数 ID；必须与 `spaceId` 同时提供，文档须属于所选空间且提问者当前可读。 |

范围不从来源页面、搜索、会话或引用中推断。提问者须在分享确认中确认所选范围；范围随首次创建固定保存，不复制文档标题、版本或正文。之后文档搬迁不会改变问题单的空间归属。服务端在创建事务内重新检查空间和文档读取资格及归属；空间归档、撤权、跨空间文档、未知字段或不完整的 documentId/spaceId 组合均拒绝创建。绑定对象不可访问时统一返回 404，不区分对象不存在与当前无权访问。

未绑定创建示例：

```json
{"category":"OTHER","description":"明确分享的问题","source":"MANUAL","shareAcknowledged":true}
```

显式绑定示例：

```json
{"category":"OTHER","description":"明确分享的问题","source":"MANUAL","shareAcknowledged":true,"spaceId":9007199254740993,"documentId":9007199254740995}
```

ID 使用 JSON 整数并按 64 位有符号整数范围校验；前端应保留大整数精度。

## 创建范围候选

用户可通过以下 POST 接口逐步选择范围；接口仅接受 JSON 正文，不接受 URL 查询参数，也不需要 `X-Request-Id`。`nameQuery` 可省略，去首尾空白后最多128个 Unicode code point；`limit` 默认20、最大100；`cursor` 只能用于同一操作者、范围和筛选条件的下一页。分页不返回总数。

| 路径 | 返回内容 | 筛选和授权 |
| --- | --- | --- |
| `/api/knowledge-gaps/scope-spaces` | 当前用户可读且未归档的 `spaceId`、`name` |
| `/api/knowledge-gaps/scope-spaces/{spaceId}/documents` | 所选空间内当前可读文档的 `documentId`、`title` |

文档候选每页重新核对空间当前 view 资格、未归档状态、文档密级和当前可读版本；空间变更、撤权、归档或迟到的旧候选不得用于创建。候选读取失败应作为错误显示，不能回退到空间/文档管理目录或展示为空列表。

## 全局主题目录

主题目录管理接口只要求当前有效身份持有精确权限 `knowledge:gap:topic:manage`；问题单读取/分派/处理、空间管理、雷达读取或角色名称均不能代替。接口成功和失败响应均使用 `Cache-Control: no-store`，拒绝 URL 查询参数、重复 JSON 键、未知字段和尾随内容。写入必须携带唯一 `X-Request-Id`；同一标识与规范化载荷重试返回原回执，不重复推进版本或审计。

| 方法与路径 | 正文 | 返回与作用 |
| --- | --- | --- |
| `GET /api/admin/knowledge-gap-topics` | 无 | 返回全局主题目录，包含启用和停用项 |
| `POST /api/admin/knowledge-gap-topics` | `name` | 创建稳定主题身份；首次为201，匹配重放为200 |
| `PUT /api/admin/knowledge-gap-topics/{topicId}` | `name`、`expectedVersion` | 按预期版本改名，稳定 ID 不变 |
| `PATCH /api/admin/knowledge-gap-topics/{topicId}/enabled` | `enabled`、`expectedVersion` | 按预期版本启用或停用；不提供物理删除 |

主题名称先去首尾空白，再按 NFC 规范化，长度为1至64个 Unicode code point；规范化后的名称在启用和停用项中全局唯一。每次有效改名或启停递增主题目录版本，过期版本返回409；停用保留既有问题分类和分类历史，之后不可供新分类选择。正整数主题 ID 使用 JSON 整数，前端须保留64位整数精度。

## 问题主主题分类与历史

分类是每张问题单唯一、可选的当前主主题，不属于问题工作流状态机。持有 `knowledge:gap:assign` 且当前可访问目标问题，或该单当前合格负责人（`knowledge:gap:handle` 且仍为当前分派），可以为非终态问题设置、修改或清除主主题。只有 `read`、雷达读取或目录管理资格不能写分类。分类候选只返回启用主题，并要求当前身份持有 assign 或 handle；分类详情和历史沿用问题单当前读取范围。

| 方法与路径 | 参数/正文 | 返回与资格 |
| --- | --- | --- |
| `GET /api/knowledge-gaps/topics` | 无 | `R<Topic[]>`；当前 assign 或 handle 身份读取启用主题候选 |
| `GET /api/knowledge-gaps/{gapId}/topic-history` | 可选 `limit`、`cursor` | `R<HistoryPage>`；当前可读问题人员读取当前主主题、topic revision 和分类历史 |
| `PATCH /api/knowledge-gaps/{gapId}/topic` | `topicId`、`expectedTopicRevision`，必需 `X-Request-Id` | `R<ClassificationReceipt>`；当前分类资格、非终态问题及启用目标主题 |

分类正文严格要求两个字段：`topicId` 为正整数或明确的 `null`（清除分类），`expectedTopicRevision` 为非负64位整数。请求须使用 JSON 整数并保留大整数精度；未知字段、缺少字段、重复 JSON 键及 URL 查询参数均拒绝。每次真实分类变化递增独立 `topicRevision` 并原子追加历史；未分类初值为0。不改变问题工作流 `version`、状态、描述、说明、方案或事件。以当前主题重提可得到 `changed=false` 幂等回执，不新增历史或递增修订。

分类锁内重新核对身份、问题可见范围、assign/当前 handler、非终态、预期 topic revision 和目标主题启用状态。终态竞争、分类并发、主题已停用或修订过期返回409。相同操作者、问题、请求标识和规范化正文重试返回原回执；其他载荷、目标或操作者复用请求标识返回409。结果未知时只能显式按原请求标识和原正文重试，并重新读取当前主题事实；不得因页面草稿相同推断保存成功。

历史按分类修订号正序分页，`limit` 默认20、最大100；游标绑定当前操作者和问题目标，不含总数。每次读取重新核对当前问题可见资格。数据库历史仅保存主题稳定身份、操作者和服务端时间，不复制问题正文、工作流事件或主题名称；响应中的主题名称与启用状态来自该主题当前目录事实，因此改名会显示新名称，停用主题仍会显示在其既有分类历史中。

方案可纯说明；资料型必须同时提供正整数 documentId/versionId，固定已发布版本属于该文档，提交时处理人与有效提问者当前均可读。确认再次核验提问者对原版本的访问，不替换最新版，不自动改为说明型；资料失效仍可明确拒绝或撤回。

## 状态与保留

`SUBMITTED` → 人工分派 `IN_PROGRESS` → 提交方案 `AWAITING_CONFIRMATION` → 本人明确确认 `RESOLVED`。本人拒绝回到 `IN_PROGRESS`；负责人退回受理为 `SUBMITTED` 并清空负责人/方案。改派更新分派代次并使旧方案失效；补充说明只递增版本，不改变当前工作身份。

本人撤回为 `WITHDRAWN`；合格受理人员带原因关闭为 `CLOSED`，即使提问者已停用也不伪造解决确认。三类终态不重开，不接受新说明、改派或方案。已分享描述/说明/方案/原因保留，**撤回停止处理，不等于删除**。不存在正文编辑或删除入口。

## 回执与未知结果

创建首次 HTTP 201，其余新动作 HTTP 200；匹配重放 HTTP 200。`data` 固定为最小回执：

```json
{"gapId":11,"resultVersion":2,"state":"AWAITING_CONFIRMATION","eventId":"ab60bf9a-8bae-4c38-b29b-e2f1a9afc9c5","solutionId":"e4eb15dd-7a1c-4d12-91bf-5a1957d14b51","replayed":false}
```

非方案动作 solutionId 为 null；方案提交/确认/拒绝携带对应不可变方案身份。回执不含问题描述、原因、资料身份或当前详情；整数身份和版本必须精确保留。

1. 响应丢失不等于提交失败。相同身份、动作、目标及未改变的规范化载荷，显式重试复用同一请求标识，返回首次结果且不重复事件/通知意图。
2. 变更内容、目标、版本或方案身份必须使用新的请求标识并重新确认，不用旧标识覆盖业务。
3. 409 后先重新读取当前事实，不能自动覆盖或确认新方案。
4. 匹配重放仍重新鉴权。改派/退回使旧负责人失去访问时，原标识核对也返回 404；清理旧内容，由当前受理人员核对，不扩权恢复旧回执。
5. 刷新、换号和恢复不自动重发；通知已读不代表处理完成。创建匹配重放不再次占额度。

## 错误类别

| HTTP | 含义 |
| --- | --- |
| 400 | 严格输入、参数、游标或请求标识无效 |
| 401 | 会话无效或过期 |
| 403 | 当前主体/功能资格或动作身份拒绝 |
| 404 | 问题不存在或当前不可访问 |
| 409 | 状态、版本、方案、候选、容量或请求绑定冲突 |
| 413 | 正文超过 64 KiB |
| 503 | 当前权限或事实依赖故障、数据库超时 |

错误封装只使用固定类别，`data=null`，不回显正文、人员名称、SQL 或底层异常。未注册的问题路径、编辑/删除/重开方法或错误媒体类型按严格输入拒绝，不回退静态 HTML；其他既有 API 的 405/415 行为不变。

## 读取与分页

| GET 路径 | 查询参数 | 当前资格 |
| --- | --- | --- |
| `/api/knowledge-gaps` | view（mine/assigned，默认 mine）、status、limit、cursor | 有效用户；assigned 另需 handle，且只返回当前分派 |
| `/api/admin/knowledge-gaps` | status、limit、cursor | 独立 read |
| `/api/knowledge-gaps/{gapId}` | 无 | 当前问题可见 |
| `/api/knowledge-gaps/{gapId}/history` | limit、cursor | 当前问题可见 |

status 只能是六种精确状态之一；不提供 OPEN 等聚合别名。limit 默认 20、最大 100。重复/未知参数、非法 gapId、损坏或跨当前人/视图/条件/问题的游标为 400。列表固定按问题创建位置倒序，历史按单内不可变结果版本正序，包含创建位置 0；输入游标不代表访问资格。

分页结构固定 `items`、`hasMore`、`nextCursor`，末页游标为 null；无 total 或隐藏占位。列表项只含 gapId、category、source、state、version、reporter、assignee、needsReassignment、createdAt、updatedAt；参与人仅为 userId/label，标签缺失可为 null，不补查完整身份目录。失效负责人对受理人员只给 needsReassignment，不暴露停用、部门或角色原因。

详情增加 description、consentVersion、capabilities、currentSolution，不嵌完整历史。capabilities 为当次 `assign`、`note`、`returnToReception`、`submitSolution`、`confirm`、`rejectSolution`、`withdraw`、`close`，只作交互提示，写入仍重新核验。currentSolution 是当前方案 entry，entryId 即供确认/拒绝使用的 solutionId；无待确认方案为 null。

历史项含 eventId、kind、resultVersion、actor、assignee、occurredAt、solutionId、entry。无文本的动作 entry 为 null；entry 含 entryId、position、kind、author、text、referenceState、reference、createdAt。历史按当前问题范围分享，没有隐藏内部评论。

## 最小候选 POST

只读候选不要求 X-Request-Id，不创建命令、事实或通知；正文固定 `nameQuery`、`limit`、`cursor`。名称最多 128 个 code point，去首尾空白，空名称不筛选；分页同上。拒绝 URL 查询名称，不回退全局人员/文档目录。

| 路径 | 当前资格 | items 字段 |
| --- | --- | --- |
| `/api/admin/knowledge-gaps/{gapId}/assignees/search` | assign + 当前问题可见 | userId、label |
| `/api/knowledge-gaps/{gapId}/solution-documents` | 当前负责人 + handle | documentId、versionId、title |

处理人候选须启用、主部门有效、完成必需改密且显式有 handle；实际分派再次核验。资料候选只筛当前处理人自身可读的当前已发布版本，不暴露提问者 ACL；提交方案时才分别核验双方。

## 资料投影

当前方案与每个历史 entry 的资料都按当前查看者独立校验，不复制标题/正文快照，不替换为最新版，不自动下载。无关联 `referenceState=NONE`、`reference=null`；可读为 AVAILABLE，reference 只有 documentId/versionId/title。

撤权、归档、删除或不可读时只保留固定不可用状态，例如：

```json
{"entryId":"e4eb15dd-7a1c-4d12-91bf-5a1957d14b51","position":2,"kind":"SOLUTION","author":{"userId":8,"label":"处理人"},"text":"明确分享的人工说明","referenceState":"UNAVAILABLE","reference":null,"createdAt":"2026-11-14T03:00:00Z"}
```

不可用响应不含资料 ID、标题或隐藏数量，人工说明仍按问题范围分享；依赖故障为整体 503，不用旧快照。已解决的本人确认事实不因后续资料变化自动改写。
