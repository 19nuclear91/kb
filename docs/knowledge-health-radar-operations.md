# 知识健康雷达运维

六类雷达、主题洞察、扫描状态和候选读取要求精确功能权限 `knowledge:health:read`，并同时要求目标空间当前 `manage` 或 `space:manage-all`。前四类信号使用最小维护管理投影；适用期两类还要求操作者当前可读该文档的当前发布版本。扫描创建另外要求 `knowledge:health:scan`。主题目录写入只要求 `knowledge:gap:topic:manage`，不由雷达、空间管理或问题处理权限推导。运营报表、权限诊断或管理员角色名称不能代替这些资格。

## 迁移与发布

当前本变更新增迁移为 **V49**，在既有 V48 后增加主题目录/修订、问题范围和分类事实、扫描任务/来源/候选表及 `knowledge:gap:topic:manage`、`knowledge:health:scan` 两项权限。V46 已引入 `knowledge:health:read`。V49 仅向迁移时存在的 ROLE_ADMIN 一次性绑定新增两项权限；其他空间管理员须通过角色权限页面显式分配。空库创建首个管理员时使用完整权限目录，重启及重复引导不恢复已经撤销的绑定。V49 脚本已编写但未执行真实迁移。

上线前先核对生产实际 Flyway 版本及现有 app/Worker 版本，备份数据库并准备识别新权限目录的兼容回退版本。仓库中的“迁移未执行”描述本次研发工作，不代表生产库当前版本。

| 生产现状 | 本次升级范围 |
|---|---|
| 已完成 V48 且既有发布协议协调完成 | 部署认识 V49 和新权限目录的 app，由 app 执行 V49；随后部署 gateway 响应保护，再发布 web 资产 |
| 低于 V48 或仍有旧发布写入者 | 按实际 Flyway 缺项依序协调此前的订阅、健康读取权限、冲突检查和专题研究发布；排空不认识新增权限目录的旧 app，按各既有发布清单排空相关 Worker，再执行迁移。不得跳过 V45–V48 的兼容门槛 |

发布顺序：核对实际版本并备份，排空不认识 `knowledge:gap:topic:manage` / `knowledge:health:scan` 的旧 app，由受控的新 app 实例顺序执行缺失迁移并确认 V49 成功，再完成全部 app 升级和流量恢复；随后部署 gateway 的 no-store 响应保护，最后发布 web 哈希资产并切换 HTML。旧 app 不能混部或在新绑定存在时直接回退。Worker 不执行 Flyway；本扫描实现由 app 执行，不要求 Worker 新增用户授权协议或迁移，但须已有符合条件的已索引向量。

六类雷达和主题洞察沿用现有 PostgreSQL、身份会话与文件预览基础设施。主题目录无需预置业务词汇。`KB_VALIDITY_BUSINESS_TIME_ZONE` 保持部署原值，默认 Asia/Shanghai，上线后不能为改变雷达口径随意调整。固定 Office 版本预览仍依赖既有 Office 配置。

发布完成后，通过角色权限页面按职责显式配置权限：雷达读取/扫描状态与候选需 `knowledge:health:read`，启动扫描再加 `knowledge:health:scan`；目标空间仍需 manage 或 `space:manage-all`。主题目录维护另授 `knowledge:gap:topic:manage`。V49 只给迁移时已有 ROLE_ADMIN 一次性增加后两项权限，不会给全部空间管理员自动授权；V46 的 read 权限仍按其既有绑定事实配置。

上线观察应关注合格管理员的成功响应、缺功能资格的 403、无目标管理范围的 404、归档空间的 409，以及网关和 app 的 no-store。确认六类清单、主题洞察与单空间范围正确；若开放扫描，确认状态入口不自动创建任务、候选固定版本及隐藏候选不占位，并关注 503、活动任务、lease 回收、并发与执行队列容量。这些属于发布环境操作说明，本次未执行，不新增为研发或归档条件。

回退先撤下新页面入口，或撤销相应功能权限/清空扫描阈值以停止新扫描受理，再使用识别 V49 表结构及新权限目录的兼容版本；保留 V49 表、问题范围和分类历史、扫描来源/候选/最近成功指针及权限绑定，不反迁移、不删业务事实，也不通过删除绑定或忽略未知权限迁就旧程序。

## 查询与故障

诊断为单空间只读查询，采用 REPEATABLE_READ 事务，服务读取总预算 6 秒、单语句最多 3 秒且受剩余期限限制。每次从数据库取得一个时间锚点，按既有固定业务时区计算日期。数量及当前页使用同一次读取快照；不同请求的结果可能因确认、改派、发布、搬迁、归档或撤权变化。

归档空间返回 409 SPACE_ARCHIVED；游标跨业务日期返回 409 RADAR_DATE_CHANGED，须从首页重新查询。依赖、预算或结果一致性失败返回 503，不返回部分统计、旧结果或虚假零。401/403/404 按当前身份、功能及资源资格处理。所有响应 no-store。

查询不生成业务状态、通知或成功写审计，不保存健康结论。日志仅固定错误类别，不含目标标识、责任人、游标、正文或原始异常。完整权限检查仍在每次请求内执行。

洞察接口 `/api/admin/spaces/{spaceId}/health-insights` 与六类 V1 雷达分离加载，共享相同的雷达读取与目标空间管理门禁。洞察在一个只读 REPEATABLE_READ 事务中使用单次数据库时钟、权限过滤的当前发布版本计数、全局主题目录修订和90日主题聚合；任一必要事实不完整都整体返回固定错误，不伪装成空列表或健康零分。评分不触发写入或通知，主题聚合只提供三位不同提问者以上的主题，不记录或输出问题原文。

全局目录修订状态保存在 V49 新增单行状态表中。目录首次创建、改名及启停和全局修订递增处于同一短事务；相同请求重放不改变修订。洞察返回的修订号与主题聚合同属同一只读快照，可用于确认名称/启用状态对应的目录版本。应用异常、授权拒绝及成功响应均由 app/gateway 设置 `no-store`；不得从共享代理缓存恢复上一空间、用户或目录修订的响应。

## 扫描任务与容量

仅显式启用扫描时设置 `KB_HEALTH_SCAN_MIN_COSINE_SIMILARITY`，值必须为十进制 `(0, 1]`，无默认值；缺省或非法值时扫描受理不可用。以下有界预算可按部署降低，默认值及合法范围如下：

| 环境变量 | 默认值 | 合法范围与约束 |
|---|---:|---|
| `KB_HEALTH_SCAN_SOURCE_LIMIT` | 1000 | 1–10000 |
| `KB_HEALTH_SCAN_CHUNK_LIMIT` | 10000 | 1–10000，且与近邻数乘积不超过250000 |
| `KB_HEALTH_SCAN_NEIGHBORS_PER_SOURCE` | 20 | 1–50，且与 chunk 上限乘积不超过250000 |
| `KB_HEALTH_SCAN_CANDIDATE_LIMIT` | 1000 | 1–10000 |
| `KB_HEALTH_SCAN_MAX_ACTIVE_SCANS` | 4 | 1–16 |
| `KB_HEALTH_SCAN_EXECUTOR_WORKERS` | 2 | 1–8 |
| `KB_HEALTH_SCAN_EXECUTOR_QUEUE_CAPACITY` | 2 | 1–64，固定有界队列 |
| `KB_HEALTH_SCAN_DEADLINE_SECONDS` | 300 | 10–3600秒 |
| `KB_HEALTH_SCAN_LEASE_SECONDS` | 30 | 5–300秒，且必须短于任务期限 |

启动前还要求当前 ACTIVE、非 local 的 embedding profile 与空间索引 profile/epoch 一致。任何前置条件或固定容量执行通道不可用时，受理失败并返回固定错误，不回退 BM25 或模型调用。扫描只处理一个空间内、发起时当前可读/已发布/已索引且 profile/epoch 匹配的固定版本集合；新上传资料只有完成现有解析与索引后才可能纳入扫描。

扫描仅由带 `knowledge:health:scan` 的管理员显式提交；`X-Request-Id` 用于创建意图幂等。app 按 lease 执行，批次和发布前重新核对发起身份代次、权限、空间、固定来源及 profile/epoch。只有完整成功才原子替换最近成功结果；撤权、来源变化、超时或依赖错误会结束该次尝试并保留旧成功结果。扫描状态及候选读取需 `knowledge:health:read` 和空间管理资格；候选查询对每对固定版本实时复核 `view`、发布资格和密级，过滤整对且不暴露隐藏数量。

运维核对 V49、扫描阈值配置、ACTIVE 非 local profile、空间向量索引的 profile/epoch、执行池和 lease 超时。失败任务使用 lease/期限恢复，不通过增加无界队列或对外部服务降级来恢复。回滚时保留扫描任务、来源快照、候选和最近成功指针数据；旧程序不应删除未知表或按 BM25 解释扫描结果。生产数据库、真实 HNSW 查询及故障恢复未在离线验证中启动或执行。

## 验证范围

本扩展只执行离线单元/组件检查、模拟 DOM、编译与静态构建；未启动应用、HTTP 测试服务器、数据库、Redis、对象存储或 Office，未做前后端联调或文档正文断言。真实 SQL、事务隔离、数据库约束、执行计划、HNSW 查询性能、迁移和浏览器联调未验证。

| 命令 | 结果 |
|---|---|
| `mvn -pl kb-app -am -Dtest=Health*,KnowledgeGap*,Conflict*,PermissionCatalogTest,AdminBootstrapRunnerTest,HealthResponseFilterTest -Dsurefire.failIfNoSpecifiedTests=false test` | 499 tests passed；覆盖本次雷达、扫描、问题范围/主题、冲突预填权限与响应过滤 |
| `mvn -pl kb-gateway -am -Dtest=KnowledgeGapRouteTest,TopicGatewayPolicyTest,ConflictResponsePolicyTest,AiQueryCacheFilterTest -Dsurefire.failIfNoSpecifiedTests=false test` | 8 tests passed |
| `mvn -pl kb-ai -am -Dtest=NoDatabaseAccessTest,KnowledgeConflictModuleBoundaryTest -Dsurefire.failIfNoSpecifiedTests=false test` | 2 tests passed；kb-ai 不带业务数据库访问能力 |
| `npm run test --prefix kb-web -- --run` | 158 files、1813 tests passed |
| `npm run typecheck --prefix kb-web` | 通过 |
| `npm run build --prefix kb-web` | 通过 |
| `openspec validate knowledge-health-radar-insights --strict` | 变更严格校验通过 |

整模块复测：`mvn -pl kb-app,kb-gateway -am test` 在 kb-app 测试阶段未通过（2734 tests，5 failures、0 errors、3 skipped）；`mvn -pl kb-gateway -am test` 未通过（96 tests，2 failures）。剩余失败分别为 app 的 `InternalPropagationTest`、`SearchContextPropagationTest`（3 项）和 `TelemetryLoggingTest`，gateway 的 `CorsConfigurationTest` 与 `ReactiveRequestContextTest`；相关定向功能测试通过。最初发现的审计前缀、权限 Mapper XML、归档 SQL 片段加载及搬迁 Controller 签名测试已按当前实现更新并通过。扫描代码只核验向量 profile/索引事实并执行受限 Mapper 查询，不调用生成式模型；HNSW SQL 只经过静态 Mapper 装载/绑定检查，没有连库执行。
