# 私有专题研究接口

专题与唯一会话共用 ID，创建后范围不可更改。公开新增接口使用 `R<T>`，成功 `code=200`；原会话接口保持原包装，元数据增加 `kind=CHAT|TOPIC`。所有响应禁止缓存。当前功能处于实施中，以下为已定义协议；端点可用状态以实施记录为准。

## 创建与候选

| 方法与路径 | 载荷/结果 |
| --- | --- |
| GET `/api/conversations/topic-options` | 固定 `protocolVersion=TOPIC_RESEARCH_V1`、enabled、maxSpaces、maxDocuments |
| POST `/api/conversations/topic-candidates/spaces` | `{keyword?,limit?,cursor?}` → `{protocolVersion,items,hasMore,nextCursor}` |
| POST `/api/conversations/topic-candidates/documents` | 同上，跨空间文档候选 |
| POST `/api/conversations/topics` | 创建成功 201，匹配重放 200 → `{protocolVersion,conversationId,replayed}` |
| GET `/api/conversations/{id}/topic-scope` | `{protocolVersion,conversationId,scopeType,members,asOf}` |

空间候选至少含一份本人当前可检索发布资料。文档候选只来自本人当前可检索发布分块；候选只返回 id、label 及文档的 spaceName，不带正文，不授予权限。

候选正文最多 16 KiB，keyword 为字面包含查询，去空白后最多 100 Unicode 码点；limit 默认 20、范围 1–100，cursor 最多 4096 字符。候选和创建拒绝 URL 查询参数、未知/重复 JSON 键及尾随 JSON。

```json
{"title":"验收要求研究","requestId":"research-2026-01","scopeType":"SPACES","spaceIds":["12","34"]}
```

```json
{"title":"项目对比","requestId":"research-2026-02","scopeType":"DOCUMENTS","documentIds":["1001","2002"]}
```

scopeType 只允许 SPACES、DOCUMENTS；对应 ID 数组必需，另一种数组必须省略，不能传 null。ID 为正整数十进制字符串，最大 Long.MAX_VALUE，不允许前导零、重复或空集合；默认最多 5 个空间或 50 份文档，可通过 app 配置下调。原顺序保存，不因分页或无权限部分受理。

title 省略为“专题研究”，明确填写时去首尾空白后 1–200 Unicode 码点。requestId 可从正文或 X-Request-Id 获取，规范化后 1–128 码点，两者同时出现必须一致。相同用户与原标识绑定标题、类型、完整有序选择；变更载荷为 409。原会话普通创建摘要保持原规则，普通/专题请求不能复用标识创建不同对象。

## 范围与会话

范围成员按 ordinal 从 0 排列，当前可展示项为 `{ordinal,status:"AVAILABLE",id,label}`，不可展示项为 `{ordinal,status:"UNAVAILABLE",id:null,label:null}`。返回的不可用位置只来自本人原选择，不披露当前隐藏资源目录。没有范围更新接口；PUT/PATCH 被拒绝。历史与删除沿用 `/api/conversations/{id}` 及其 turns 路径。

候选第一页提交 `{"keyword":"验收","limit":20}`。服务端仅在还有下一页时返回 nextCursor；下一页使用同一 keyword/limit 和该 cursor。换用户、换空间/文档用途或换条件必须从首页开始；游标不包含原关键词，不能代替当前授权，翻页撤权后资料会消失。

创建回执示例：`{"code":200,"message":"ok","data":{"protocolVersion":"TOPIC_RESEARCH_V1","conversationId":"1001","replayed":false}}`，HTTP 201。响应未知时按原 requestId 和完整原载荷核对；匹配回执 HTTP 200、replayed=true。调低创建上限或关闭新创建开关后，合法原请求仍可匹配重放；当前名称应另读 topic-scope。删除后原请求为 404，不自动换标识重建。

范围投影示例：`{"protocolVersion":"TOPIC_RESEARCH_V1","conversationId":"1001","scopeType":"SPACES","members":[{"ordinal":0,"status":"UNAVAILABLE","id":null,"label":null},{"ordinal":1,"status":"AVAILABLE","id":"34","label":"项目资料"}],"asOf":"2026-12-05T12:00:00Z"}`，实际位于 `R.data` 中。

本人 DELETE `/api/conversations/1001` 首次及重复删除均为 204、无响应体；他人统一 404。无效混合范围返回 HTTP 400、`{"code":500,"message":"专题请求参数无效","data":null}`；错误不会点名哪个资源不合格。专题在会话受保护路径内，所有成功及拒绝响应均使用 no-store。专题固定错误码通过 `X-Topic-Error` 返回；内部范围变化为 `TOPIC_CONTEXT_CHANGED`。

专题新生成仍提交 `{question,requestId,expectedLastTurnSeq}`，附 `X-Topic-Research-Version: 1`。空间/文档集合、角色、历史和来源不得出现在轮次正文。服务端根据已保存 kind 和范围执行；该头只是兼容能力声明。

## 内部版本化协议

全部内部操作使用 `/internal/conversations/{operation}`，独立签名绑定方法、路径、正文、用户令牌和 nonce；不经公开网关转发。

| 操作 | 核心输入 | 成功结果 |
| --- | --- | --- |
| check-v2 / begin-v2 | conversationId、question、requestId、expectedLastTurnSeq | State：protocolVersion、kind、conversationId、scopeDigest、turn |
| prepare-v2 | execution | Prepared：protocolVersion、kind、conversationId、turnId、scopeDigest、history |
| retrieve-topic-v1 | execution、scopeDigest、historyIds、candidates、topK | Retrieval：protocolVersion、conversationId、turnId、scopeDigest、hits |
| seal-v2 | execution、scopeDigest、kind、parents、citations | 原执行的 accepted 确认 |

State.turn 核对无轮次时为 null，其他时候包含 turnId、turnSeq、status、replayed 和 execution。execution 仅首次受理返回，绑定 conversationId、turnId、ownerUserId、executionEpoch、authEpoch、ticket；禁止公开。

Prepared.history 包含完整轮次的 id、turnSeq、question、answer、sources；sources 是完整传递依赖的 documentId/versionId。专题需同时满足当前范围及读取资格。普通会话 scopeDigest 必须为 null，专题必须为 64 位小写 SHA-256。缺 kind、未知协议或缺少必需字段不能回退为普通会话。

Retrieval.hits 为真实召回的版本材料：docId、docTitle、chunkId、versionId、content 及可空的版本号、页码、标题路径、结构类型、来源行/字符/定位提示。空 hits 也返回完整身份。AI 仍按预算裁剪材料，引用保留固定版本；本轮参考来源不代表逐句证据。

## 错误与验证范围

401 无有效身份；403 身份停用或强制改密；404 他人、已删、不可见目标；400 输入无效；409 原请求冲突或 TOPIC_CONTEXT_CHANGED；413 正文超限；429/503 容量、依赖、开关或协议不可用。错误不回显资源及正文。依赖失败不是合法空结果，不去掉范围重试。

当前验证仅限进程内单元/组件及静态构建；未连接数据库、Redis、模型或解析服务，也未进行浏览器/前后端联调。
