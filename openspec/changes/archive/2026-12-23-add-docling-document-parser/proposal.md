# Proposal

## Why

Worker 当前只提供 `DocumentParser` 接口和未配置实现，缺少真实解析服务时会暂停领取普通解析任务。新上传文件因此无法形成“原件解析—结构化分块—Embedding—索引发布”的完整链路。

项目已确定使用官方 Docling Serve `v1.43.0` 的 v1 API。现在需要把该外部服务接入 Worker，同时保留现有任务租约、资源预算、失败分类、结构快照和原子发布边界。

## What Changes

- 在 `kb-worker` 中实现 Docling 文档解析适配器，调用官方 `POST /v1/convert/file` 同步接口。
- 使用 `X-Api-Key`、multipart 文件上传和 JSON 输出，解析 `json_content` 为项目统一的 `ParsedDocument`。
- 保留标题层级、正文、列表、表格、页码、来源定位、解析器版本、截断状态和解析问题。
- 在现有二维 `tableCells` 基础上增量增加可选结构化表格信息，保存单元格跨度、坐标和必要的 Docling provenance，不破坏现有冲突分析、版本差异和分块消费者。
- 增加 Docling URL、API Key、连接/读取超时、响应上限和输出字符上限配置，并在本地配置未就绪时继续保持解析任务不可领取。
- 使用独立 HTTP 客户端隔离用户会话、内部签名、追踪传播头和供应商响应正文；超时、租约失效或取消时中止本地请求并丢弃迟到结果。
- 将 HTTP 408、429、5xx、网络故障和超时纳入可重试路径，将认证拒绝、输入无效、格式不支持、协议错误和解析错误纳入永久失败路径。
- 增加适配器、Docling JSON 映射、限额、超时、取消、脱敏和失败分类测试，并补充 Docling 服务配置与运维说明。

## Capabilities

### New Capabilities

无。本变更实现现有文档解析能力的具体外部适配器。

### Modified Capabilities

- `document-parsing`: 明确 Docling Serve v1.43.0 适配器的请求、响应、结构映射、资源限制、取消和失败分类行为。

## Impact

- **代码**：`kb-worker` 解析适配器、解析模型、表格结构模型、配置绑定、HTTP 客户端和测试。
- **协议**：Worker 到 Docling Serve 的内部 HTTP v1 API；外部服务不向浏览器暴露。
- **现有消费者**：保留二维 `tableCells` 兼容 `kb-app`、`kb-ai`、版本差异和冲突分析；新增结构化字段按需读取。
- **配置**：新增 Docling 服务地址、API Key、超时、响应大小和解析输出限制。
- **运行环境**：假设已有固定版本的 Docling Serve `v1.43.0` 服务，使用官方 `/v1/convert/file`、`X-Api-Key` 和 `json_content` 响应合同。
- **数据库**：优先复用现有 JSON/结构元数据字段；若结构化表格信息无法在现有快照字段中无损保存，设计阶段明确最小迁移范围。
