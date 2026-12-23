# Design

## Context

Worker 已有对象存储读取、任务租约、流水线预算、结构分块、Embedding、结构快照和原子发布能力。`DocumentParser` 目前只有未配置实现，缺少外部解析服务时任务会在领取前暂停。现有 `document-parsing` 规格要求解析结果保留结构、来源定位、表格单元格和质量问题。

本变更假设已有稳定运行的 Docling Serve `v1.43.0`，使用官方 v1 API、`X-Api-Key` 和 `POST /v1/convert/file`。Worker 通过同步文件上传取得 `document.json_content`，不使用 Docling 的 URL source、异步任务或回调接口。

## Goals / Non-Goals

**Goals:**

- 完成真实原件到 `ParsedDocument` 的 Docling 接入。
- 保留阅读顺序、标题层级、页码、provenance、表格二维视图和可选结构化表格信息。
- 保持现有租约、预算、失败分类、重试、死信和发布门禁。
- 在请求、响应、日志和指标边界隔离敏感信息。
- 让版本结构快照保存 Docling 产生的结构化表格扩展。

**Non-Goals:**

- 在 Worker 内引入 PDF、Office 或 OCR 解析库。
- 让浏览器或业务服务直接访问 Docling。
- 使用 Docling 生成图片描述、RAG 分块或替代现有 Embedding。
- 引入异步 Docling 任务队列、回调或供应商侧取消协议。
- 改变当前发布策略、审核状态机、权限规则或检索算法。

## Decisions

### 1. 使用独立的同步 Docling HTTP 客户端

适配器在现有 `parse` 分层下增加 Docling 专用实现和配置。HTTP 客户端使用独立实例，连接和读取超时取配置值与流水线剩余预算的较小值；请求只发送 multipart 文件和固定解析参数。

选择同步文件接口是因为当前 `DocumentParser` 是同步调用契约，能够直接把对象存储流交给外部服务，也避免在本次变更中引入任务 ID、轮询、结果清理和租户绑定。Docling 的异步接口和官方资料中的取消能力不足属于后续独立问题。

### 2. 使用 `json_content`，按 Docling body 顺序解析

适配器读取 Docling JSON 的文档节点、文本项、表格项和 provenance，沿 body 树递归解析子项，按顺序生成结构块。标题节点更新标题路径；正文、列表、代码和表格映射到现有结构类型。图片只保留已有文本/说明，无法索引的图片内容不生成虚构正文。

使用 JSON 是因为官方文档说明 JSON 保留完整表格模型和单元格跨度；Markdown 导出会展平合并单元格。

### 3. 表格采用兼容的增量扩展

保留 `List<List<String>> tableCells` 作为现有消费者的稳定二维视图，新增可选的结构化表格模型，包含表格行列、单元格文本、行列起点、`rowspan`、`colspan` 和来源坐标。非表格块没有该扩展。

`kb_doc_chunk.structure_metadata` 继续保存分块级表格元数据；版本结构快照新增可空 `table_structure JSONB` 列，保留完整结构化表格。原有 `table_cells JSONB` 保持数组形状，避免破坏 `kb-app` 和 `kb-ai` 的既有读取逻辑。

表格被分块时，分块元数据只保存当前分块覆盖的单元格；版本快照保存完整表格，作为版本差异和后续结构化读取的权威来源。

### 4. 源坐标使用现有字段并保留 Docling provenance

页码写入 `pageNo`。Docling bounding box、item ref 和其他稳定来源标识规范化后写入 `SourceLocation.locator`；只有能可靠转换的行/字符范围才写入对应字段。未知坐标保持 null，不用计算值冒充原文范围。

### 5. 适配器内部先校验响应，再进入统一模型

响应读取使用有界响应订阅器和有界 JSON 深度；响应体读取期间仍受流水线取消和读取期限控制。先校验 HTTP 状态、Docling `status`、`document` 和 `json_content`，再创建结构块。`partial_success` 在存在合法结构块时按错误条目数量记录固定脱敏警告，不持久化供应商原始错误正文；错误状态、空结构和不合法协议抛出固定解析异常，交给现有 `FailureClassifier`。

`maxExtractedChars` 在结构块边界执行。截断时保留完整的已完成块、设置 `truncated` 并增加固定警告，禁止切断单元格后伪装为完整内容。

### 6. 失败分类复用 Worker 既有恢复路径

适配器提供稳定的异常类型和错误码，`FailureClassifier` 按以下规则处理：

- 连接失败、连接/读取超时、408、429、5xx：可重试。
- 401、403、413、其他 4xx：永久失败。
- Docling failure、无效 JSON、缺失 `json_content`、结构校验失败：永久失败。
- 租约失效、流水线取消和本地截止：保持租约失守/超时的既有语义，不伪造供应商失败。

错误摘要只保留固定分类和受限脱敏消息，不保存远程错误正文。

### 7. 迁移采用 app 单点 V51

新增 `V51__docling_table_structure.sql`，为 `kb_document_version_block` 增加可空 `table_structure JSONB`，附带表和字段注释及 JSON 类型约束。`kb-app` 先执行迁移，之后发布 Worker；Worker 不运行 Flyway。旧 Worker 仅忽略新列，回退时保留列和已写入结构数据，不反迁移。

## Risks / Trade-offs

- **Docling 版本升级改变 JSON 结构** → 锁定 `docling-serve v1.43.0` 和镜像 digest；在适配器测试中保存最小协议 fixture，并把版本写入解析元数据。
- **客户端断开后外部服务仍继续计算** → Worker 立即释放业务结果写入资格但保持本地执行槽位直到 HTTP 工作退出；监控外部解析服务资源。真正的供应商侧取消另行立项。
- **表格结构扩展增加 JSON 体积** → 对单元格文本、行列数、跨度、locator 和 JSON 字节数设置上限，超限返回永久协议错误或受控截断，禁止无界保存。
- **Docling provenance 不提供行/字符范围** → 保留页码和规范化 locator，其他字段明确为 null；不从 Markdown 或字符搜索推测坐标。
- **不同格式解析质量差异** → 保留 Docling 的 warning/error 和截断状态；本变更只使用合成 Docling JSON 协议 fixture 验证映射，不把真实文档内容质量测试纳入任务清单。
- **外部解析服务认证或网络故障** → 使用独立 API Key、内网地址、固定超时和现有退避；不把 401/403 当作可重试故障。

## Migration Plan

1. 发布并验证 `kb-app` 的 V51 迁移。
2. 在 Worker 配置中提供固定 Docling URL、API Key、超时和限额。
3. 发布带 Docling 适配器的 Worker，确认健康指标和解析领取状态。
4. 使用进程内协议 fixture 验证 JSON 映射、表格快照、截断、错误分类和迟到结果隔离。
5. 真实 Docling 服务联调、真实文件质量评估和完整上传链路验收另行安排，不作为本变更的实现任务。
6. 回退时先停止新 Worker 并保持对象删除保护，回到旧 Worker；保留 V51 列和已写入数据，不反迁移。

## Open Questions

无。Docling 版本、官方 v1 合同、同步调用、表格增量扩展和迁移策略已确定。
