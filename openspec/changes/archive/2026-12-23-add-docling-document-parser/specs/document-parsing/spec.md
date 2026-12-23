# Spec Delta

## ADDED Requirements

### Requirement: Docling 解析请求必须使用固定的官方 v1 合同

已配置的解析适配器 SHALL 通过 `POST /v1/convert/file` 以 multipart 上传单个原件，使用 `X-Api-Key` 认证并请求 JSON 输出。解析响应 SHALL 从 `document.json_content` 取得统一文档材料；不得通过 URL 让解析服务自行读取对象存储。

#### Scenario: 成功上传并取得 JSON 文档
- **WHEN** Worker 以合法文件名、MIME 类型和原件流调用解析适配器，Docling Serve 返回 `status=success` 且包含 `json_content`
- **THEN** 适配器返回可进入现有分块流程的结构化文档，并记录 Docling 解析器身份和版本

#### Scenario: 缺少 JSON 内容
- **WHEN** Docling Serve 返回成功状态但缺少对象、`json_content` 或必要的文档结构
- **THEN** 适配器报告固定协议错误，文档版本不得进入可检索状态

### Requirement: 解析服务配置未就绪时必须安全关闭

适配器 SHALL 要求解析服务 URL、API Key、连接超时、读取超时和响应上限均满足合法范围。任一必要配置缺失或非法时，适配器 MUST 声明不可用；Worker MUST 在领取任务、增加尝试次数和读取原件前保持既有暂停行为。

#### Scenario: 缺少解析服务密钥
- **WHEN** Worker 启动时未提供解析服务 API Key
- **THEN** 解析适配器不可用，健康状态报告外部解析服务不可用，待解析任务保持排队

#### Scenario: 配置恢复后重新启用
- **WHEN** Worker 使用合法 URL、密钥和限额重新启动
- **THEN** 适配器声明本地配置就绪，任务可按既有容量和租约规则领取

### Requirement: Docling 文档必须转换为有序结构块

适配器 SHALL 按 Docling 文档阅读顺序输出标题、正文、列表、代码和表格结构块，标题路径 SHALL 由文档层级计算。可用的页码、来源范围或 Docling provenance SHALL 被保留；无法确认的坐标必须保持未知。

#### Scenario: 标题正文列表和表格
- **WHEN** Docling JSON 包含标题、段落、列表项和表格
- **THEN** 输出按原阅读顺序生成对应结构块、标题路径和表格单元格，不把整份文档压成一段无结构文本

#### Scenario: 缺少精确坐标
- **WHEN** 某个结构块只有页码或没有可用 provenance
- **THEN** 输出已知页码或明确未知坐标，不伪造行号和字符范围

### Requirement: 表格结构扩展必须保持现有消费者兼容

表格结构 SHALL 同时保留现有二维 `tableCells` 视图和可选的结构化单元格信息。结构化信息 SHALL 支持单元格行列位置、`rowspan`、`colspan`、来源坐标及必要的原始单元格身份；既有只读取二维单元格的检索、冲突分析和版本差异流程 SHALL 继续获得兼容数据。

#### Scenario: 合并单元格表格
- **WHEN** Docling JSON 返回包含合并单元格的表格
- **THEN** 二维 `tableCells` 仍可供现有流程使用，同时结构化表格信息保存合并范围和来源坐标

#### Scenario: 非表格块
- **WHEN** 结构块不是表格
- **THEN** 二维表格字段和结构化表格字段均为空，不向普通文本块附加虚构表格信息

### Requirement: 解析输出必须服从既有大小和字符预算

适配器 SHALL 在请求和响应阶段执行文件大小、响应字节数、JSON 深度和抽取字符数限制。达到抽取字符上限时必须在结构块边界截断，设置截断状态并追加固定警告；不得静默裁剪或把截断结果声明为完整解析。

#### Scenario: 响应超过字节上限
- **WHEN** Docling 响应超过适配器配置的最大响应字节数
- **THEN** 适配器停止消费响应并报告永久协议错误，不保存正文或远程错误正文

#### Scenario: 抽取字符达到上限
- **WHEN** 结构化内容达到 `maxExtractedChars`
- **THEN** 结果保留已完成的结构块，标记 `truncated=true` 并记录可诊断警告，后续索引遵守既有截断语义

### Requirement: Docling 结果状态和 HTTP 错误必须决定恢复路径

适配器 SHALL 将网络故障、连接/读取超时、HTTP 408、429 和 5xx 归为可重试错误；HTTP 401、403、413、其他 4xx、无效输入、格式不支持、协议错误及解析错误归为永久错误。`partial_success` 仅在存在可索引结构块时作为带警告结果；警告数量和固定分类须保留，供应商原始错误正文不得持久化，否则作为解析错误处理。

#### Scenario: 服务暂时不可用
- **WHEN** 请求超时、连接失败或服务返回 408、429、5xx
- **THEN** 任务按现有退避策略重试，并保存固定的脱敏失败分类

#### Scenario: 认证失败或输入不支持
- **WHEN** 服务返回 401、403、413 或明确表示输入无效/格式不支持
- **THEN** 任务立即进入永久失败路径，不重复消耗自动尝试次数

#### Scenario: 部分成功含可用内容
- **WHEN** 服务返回 `partial_success`、至少一个合法结构块和解析警告
- **THEN** 结果保留结构块以及与供应商错误条目数量对应的固定脱敏警告，是否进入索引仍由既有错误/警告门禁决定

### Requirement: 取消和迟到结果必须隔离

同步解析请求达到流水线截止、任务租约失效或执行被取消时，适配器 SHALL 中止本地 HTTP 等待并停止后续解析处理。任何迟到响应 MUST 被丢弃，不得写入分块、结构快照、索引状态或发布状态；适配器不得把本地中止解释为供应商已经停止计算。

#### Scenario: 任务租约失效后返回结果
- **WHEN** Worker 已检测到租约失效，Docling 随后返回完整 JSON
- **THEN** Worker 不交付该结果、不写回失败、不改变槽位之外的业务状态

#### Scenario: 流水线超时
- **WHEN** 解析请求超过剩余流水线预算
- **THEN** 本地请求被中止并按既有超时恢复路径处理，不启动新的解析请求

### Requirement: 第三方解析请求必须隔离敏感信息

发送给 Docling 的请求 MUST 仅包含解析所需的文件和固定解析参数，不得携带用户会话令牌、内部签名、`traceparent`、`tracestate` 或 baggage。日志、指标、失败摘要和告警不得包含 API Key、原件正文、对象键或供应商完整错误正文。

#### Scenario: 追踪和身份头存在
- **WHEN** Worker 当前任务带有内部身份或追踪上下文
- **THEN** Docling 请求不包含这些传播头，Worker 本地任务日志仍可按既有规则关联执行

#### Scenario: 供应商返回敏感错误
- **WHEN** Docling 返回包含正文、密钥或内部路径的错误
- **THEN** 持久化和告警只保留固定分类及受限脱敏摘要

## MODIFIED Requirements

### Requirement: 原件内容抽取必须通过第三方服务完成

系统 SHALL 将所有格式的原件内容抽取交给第三方服务，包括 PDF、Office、TXT 和 Markdown。Worker MUST 仅通过 `DocumentParser` 接入第三方服务，不内置文件解析引擎，也不提供本地解析回退。统一结果转换、分块、向量化和索引发布仍由本系统负责。当前正式适配器使用 Docling Serve v1.43.0 官方 v1 API；协议、配置、资源限制和失败处理 MUST 遵守 `document-parsing` 规格中的 Docling 要求。

#### Scenario: 未接入第三方服务

- **WHEN** Worker 未装配第三方解析适配器，或适配器声明本地配置未就绪
- **THEN** 系统明确报告解析不可用，并在领取任务、增加尝试次数和改变版本状态前停止
- **AND** 待解析任务保持排队，不读取原件、不生成占位解析结果、不回退本地解析

#### Scenario: 接入第三方解析适配器

- **WHEN** Worker 装配已就绪的第三方 `DocumentParser` 实现
- **THEN** 原件内容抽取由该适配器调用外部服务完成，统一结果进入既有分块、向量化和发布流程
- **AND** 当前 Docling 适配器按固定的官方 v1.43.0 协议运行，并遵守既有质量、资源限制与失败契约
