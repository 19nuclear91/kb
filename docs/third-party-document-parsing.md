# 第三方文档解析接入

所有格式的原件内容抽取均交给第三方服务，包括 PDF、Office、TXT 和 Markdown。本项目不再内置文件解析引擎，也不提供本地解析回退。上传格式、大小和安全检查继续由 `DocumentFilePolicy` 负责；它不承担知识库正文抽取。

## Docling Serve 接入状态

Worker 已提供 Docling Serve v1.43.0 适配器，固定使用官方 v1 API 的 `POST /v1/convert/file`、`X-Api-Key` 和 JSON `document.json_content`。适配器通过独立 JDK HTTP Client 上传对象存储读取的原件流，不让 Docling 通过 URL 自行读取对象存储，也不向外部服务传播用户令牌、内部签名或追踪头。

运行配置使用 `KB_WORKER_DOCLING_BASE_URL`、`KB_WORKER_DOCLING_API_KEY`、`KB_WORKER_DOCLING_CONNECT_TIMEOUT_SECONDS`、`KB_WORKER_DOCLING_READ_TIMEOUT_SECONDS`、`KB_WORKER_DOCLING_MAX_REQUEST_BYTES`、`KB_WORKER_DOCLING_MAX_RESPONSE_BYTES`、`KB_WORKER_DOCLING_MAX_JSON_DEPTH` 和固定的 `KB_WORKER_DOCLING_PARSER_VERSION=1.43.0`。上传原件和响应正文均受字节上限保护。服务地址和密钥缺失时，`DocumentParser` 为不可用，启动日志提示“第三方解析服务未配置，暂停领取解析任务”；`/actuator/health` 的 `documentParser` 组件为 `OUT_OF_SERVICE`，领取前不读取原件、不增加尝试次数。

本项目不在 Worker 内安装 Docling Python 包，也不提供本地解析回退。Docling 服务由独立部署单元提供，地址只能通过受控服务端配置注入；API Key 不进入前端配置、日志、错误摘要或指标。

任务领取服务在锁定 Embedding 控制状态、领取租约和增加尝试次数前检查解析接入状态。未就绪时，新上传及待解析版本继续排队，既有已发布版本不因缺少解析器而重新处理。直接调用流水线同样会在下载原件前明确失败，不会生成占位正文、分块或向量。

## 适配器边界

服务确定后，在 Worker 中提供一个实现 `com.zhishiku.kb.worker.parse.DocumentParser` 的 Spring Bean，默认不可用实现会自动退出装配。

- `parse`：把传入的原件流交给第三方服务，返回服务抽取的文本；不得在 Worker 内自行解析原件。
- `parseDocument`：Docling 适配器覆盖带流水线预算的入口，将 JSON 响应转换为 `ParsedDocument`，保留结构块、标题路径、表格行列、合并单元格、来源坐标、解析器标识和版本、截断与质量问题。纯文本服务可使用接口默认的结果包装；该包装仅转换服务已抽取的文本。

Docling `partial_success` 的供应商错误条目只转换为固定分类警告并保留条目数量；原始错误消息不写入解析问题或告警，避免持久化内部路径或密钥等内容。响应体在读取期间受字节上限、流水线期限和取消信号共同约束。
- `isAvailable`：只表达本地接入配置是否就绪，不执行网络请求、不读取原件。缺省为 true，配置不完整的适配器应返回 false。该状态不表示远程服务已通过连通性检查。

适配器自行负责认证、文件上传、服务协议、连接与响应超时、响应大小上限、字符预算、取消及错误映射。不得将服务密钥、原件正文或远程错误体写入日志和失败摘要；不得静默忽略 `maxExtractedChars`。HTTP 408、429、5xx、网络故障和超时可重试；认证拒绝、其他 4xx、协议错误和解析错误进入永久失败。

HTTP 适配器必须使用自建隔离客户端，不得复用或克隆注入的 `RestClient.Builder`/`WebClient.Builder`。不得向解析服务传播 `traceparent`、`tracestate`、baggage、用户会话令牌或内部服务签名；供应商返回的追踪头不得改写本地上下文。清空默认请求头或过滤器不足以隔离 WebClient，复用客户端时还必须禁用其 `ObservationRegistry`。任务的本地解析子跨度仅用于内部日志关联，不允许记录对象键、原件内容或解析器原始错误体。

Worker 继续负责对象存储读取、任务租约、失败恢复、统一结果分块、Embedding 及原子发布。现有文件与字符限制、`KB_TASK_TIMEOUT_SECONDS` 仍有效；原本地解析堆和解析超时配置已移除，不再使用。

## 验证范围

离线测试覆盖未配置时的装配和健康状态、Docling 请求合同、JSON 结构映射、合并单元格、截断、失败分类、请求头隔离及既有结构分块和快照兼容。测试使用合成 JSON 和进程内受控 HTTP 服务，不启动真实 Docling、数据库、Redis、对象存储或 Embedding 服务。真实第三方服务联调和真实文档质量评估不属于本变更的离线验收。

2026-10-24 在 PowerShell 下执行：

- `mvn -o -pl kb-worker -am clean verify '-Dtest=*,!JavaSourceConventionTest' '-Dstyle.color=never'` 通过：kb-common 39 项、kb-worker 112 项测试，失败、错误、跳过均为 0，Worker 完成打包。
- 默认验证先被现有 `JavaSourceConventionTest` 阻断，报错涉及账号管理反馈、资源能力等现有记录类型的文档规范；本次未修改这些规范问题，相关验证明确排除该测试。
- `mvn -o test-compile '-DskipTests' '-Dstyle.color=never'` 全模块通过。
- `openspec validate document-parsing --type spec --strict` 通过。
- 检查新 Worker JAR，未包含已移除的本地解析实现及其解析依赖。

## 版本结构快照

从 V40 起，Worker 在 `ChunkPublisher.publish` 的发布事务中，在分块写入后、更新 `indexed` 前替换版本快照。快照保存归一化后的非空结构块、标题路径、页码与来源坐标、完整二维表格单元格及可选的 `table_structure`，以及解析器身份、截断标记、领取任务 ID 和执行周期。`table_structure` 保存单元格位置、`rowspan`、`colspan`、单元格来源坐标和必要的稳定标识；旧 `table_cells` 继续供既有消费者使用。大表格仍保存为一个完整块，检索分块的容量和重叠规则不变。

快照与分块原子提交；任一写入失败均回滚。已有发布证据的版本不会被覆盖。快照只用于版本对比，不参与搜索、问答召回、向量重建或发布门禁；没有快照时不从检索分块拼接，也不重新调用解析器。旧 Worker 发布的版本不会自动补齐。

发布顺序是 app（完成 V40/V51 迁移）、Worker、web。Worker 不运行 Flyway，启动时用 `to_regclass` 检查快照表，任一缺失即启动失败并提示先完成 app 迁移。读取方还必须核对任务 ID、当前执行周期和 `index_status = 'indexed'`，刷新期间及回退到旧 Worker 后的过期快照不可用于对比。V51 回退保留新增列和已写入数据，不反迁移。
