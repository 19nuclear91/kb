# knowledge-conflict-checks 实现核验

本文件保留首次核验记录。后续用户要求循环verify时发现并修复4项WARNING，最终结果以[二次verify及修复复验](verification-report-2.md)为准。

日期：2026-12-01。依据本变更 proposal、design、tasks 和三份 delta，对代码、迁移、公开/内部协议及离线测试进行核对。采用 `openspec-verify-change` 的完整性、正确性与一致性检查；真实环境验证明确排除，未启动服务、HTTP测试服务器、数据库、Redis、解析器或浏览器联调。

## 结论

| 维度 | 核对结果 |
|---|---|
| 完整性 | 39项任务的交付实现与验收证据已核对；45个新增需求均找到实现，无修改、移除或重命名需求 |
| 正确性 | 三份规格共141个场景逐组核对代码分支和离线测试；模型语义效果只核对指令、输出约束与合成输入处理，不推断真实模型效果 |
| 一致性 | 当前view/edit、固定发布来源、完整材料、逐对一次调用、私有历史、独立结算、180天期限、技术分层及默认关闭符合设计 |

首次核验时未发现待处理的 CRITICAL、WARNING 或 SUGGESTION；后续问题及最终修复见二次报告。该结论适用于约定的离线实现验收，不代表部署或真实运行验收。核验后的主规格同步与归档见[归档记录](archive-record.md)。

## 需求与场景证据

以下编号按各delta中Requirement出现顺序，仅用于本报告。表中场景数合计141。Java类可由同名文件定位：app业务类位于 `kb-app/src/main/java/com/zhishiku/kb/app/service/impl/conflict/`，对应测试位于同包 `src/test/java`；AI分析类在 `kb-ai/.../model/`，编排在 `service/impl/conflict/`；前端在 `kb-web/src/knowledgeConflicts/`。

### knowledge-conflict-checks：19需求、60场景

| 需求 | 场景数 | 实现及离线证据 |
|---|---:|---|
| 1 发起与本人复核当前编辑资格 | 4 | `ConflictAccess`、`ConflictPreflightService`、`ConflictReviewService`；`ConflictAccessTest`普通编辑/管理无阅读/失效主体，`ConflictPreflightServiceTest`认证代次及发送前撤权 |
| 2 历史读取与编辑资格分开 | 2 | `ConflictHistoryService.project`独立view与editable；`ConflictHistoryServiceTest.hiddenReferenceContributesNoContentStatusUsageOrCountAndEditLossKeepsReadOnlyHistory` |
| 3 主动固定比较范围 | 3 | `ConflictCreateService`、`ConflictCheckSequence`；创建/访问测试覆盖自比较、重复、最多5份及完整集合绑定，序列测试只处理所选对 |
| 4 跨空间逐项核验 | 3 | `ConflictAccess`、候选Mapper；`ConflictAccessTest`跨空间、参考无edit、管理不代替view，`ConflictAdmissionQueriesTest`过滤后分页 |
| 5 搬迁后使用当前授权 | 3 | 当前空间/版本权限查询及执行许可；`ConflictAccessTest.allowsReadableCrossSpaceSourceAfterRelocationAndUsesItsCurrentSpace`与前端候选搬迁/撤权用例 |
| 6 当前发布版本选择 | 3 | `ConflictAccess`与`ConflictCreateService.parse`；历史版本、无当前发布、适用期修订变化、非PUBLISHED/OBSERVED_CURRENT拒绝用例 |
| 7 固定来源版本上下文 | 3 | `ConflictSnapshotBinding`、`ConflictPreflightService`；快照代次、正文/表格摘要、Unicode及同版本日期更正用例 |
| 8 仅当前合格原发起人读取 | 3 | `ConflictHistoryService`归属与主文档view；访问/历史测试覆盖猜测他人ID、主文档撤权、主体失效 |
| 9 逐对派生内容和统计可见性 | 2 | `project`先过滤参考再构造疑点、用量和counts，`list`使用授权查询；历史测试覆盖稀疏集合、参考升密及撤权竞争 |
| 10 每对独立执行结果 | 3 | runner独立终态及检查收尾；创建测试保留不可用对，模型测试拒绝非法输出，前端区分空成功、超限、解析/输出截断和失败 |
| 11 新鲜度与执行分开 | 5 | `ConflictHistoryService.current`、`ConflictHistoryMaterial`；新发布/日期修订、旧结果只读、写入拒绝、不可核验及依赖读取失败用例 |
| 12 来源变化历史只读 | 3 | history的`canReview`及review保存前重核；历史/复核测试禁止旧来源新写入，前端展示原版本/原日期/原意见 |
| 13 原证据不可核验停止派生展示 | 2 | `ConflictHistoryMaterial.evidence`逐字区间核验，失败清空整对findings；历史材料与页面撤权测试 |
| 14 本人意见不修改资料 | 2 | `ConflictReviewService`追加修订；复核测试保留旧意见、原证据及空正文审计，无资料更新调用 |
| 15 并发与幂等复核 | 3 | 请求锁、检查/来源锁、预期修订、意见/审计/回执同事务；复核测试原请求一次写入、当前授权重核、并发唯一胜出及回执失败回滚 |
| 16 原检查重试不再分析 | 3 | `ConflictCreateService.replay`、唯一发送意图、`ConflictExecutionRecovery`；并发创建、失联恢复与重复调度用例 |
| 17 取消停止后续并隔离迟到 | 3 | `ConflictCancelService`、runner锁内终态竞争；`ConflictExecutionRaceTest`完成/取消各胜出及迟到只补用量，sequence停止后续未发送对 |
| 18 明确内容生命周期 | 8 | V47独立usage及受限外键、`ConflictContentService`和一分钟清理；内容测试活动拒绝、结算待确认拒绝、180天不等结算、锁后重核、墓碑重放与结算竞争 |
| 19 诊断及缓存边界 | 2 | 固定异常目录、app/gateway响应过滤器、内部独立签名；控制器/过滤器/模型传输及前端错误测试验证no-store、固定错误和正文隔离 |

### knowledge-conflict-analysis：14需求、46场景

| 需求 | 场景数 | 实现及离线证据 |
|---|---:|---|
| 1 每次只分析固定双方 | 3 | `ConflictAnalysisModel.sourceView`只发送main/reference、无tools；`ConflictAnalysisModelTest.exactBoundaryMeasuresAndSendsTheSameCompleteMessageOnce`核对最终编码，指令把文档当数据 |
| 2 完整解析材料 | 5 | create快照状态与preflight完整读取；创建测试覆盖缺失、旧代次、空、截断、无效表格、过量以及读取异常不伪装缺失 |
| 3 在途来源变化拒绝交付 | 2 | preflight首次、周期、交付核验与runner提交前核验；编排/runner测试撤权丢正文保留用量，history保留旧完成事实 |
| 4 完整输入超限拒绝 | 2 | `BudgetGuard`使用最终完整请求，字节与token先验；模型边界测试超限零调用，逐对序列不遗漏其他可执行对 |
| 5 相同事项及条件疑点 | 4 | `ConflictModelOutput.INSTRUCTION`限定五类、条件不足与不重叠范围；输出测试保留双方条件与待核实，拒绝FLOW等非法类型；无真实语义效果主张 |
| 6 数值单位及条件口径 | 3 | `ConflictValueNormalizer`保留原始表达并有限规范化；金额等价、不同单位/比较符、期限起点表驱动用例 |
| 7 双方精确证据 | 4 | `validateEvidence`完整遍历、Unicode区间与表格条件，原定位由history重建；输出/历史材料测试伪造来源、单个非法引用、表格条件、未知页码 |
| 8 完整输出校验 | 3 | 严格JSON、字段/条目/字节界限、正常终结；输出测试空列表、重复键、尾随数据、截断及部分非法整对失败 |
| 9 格式预算及部门共享额度 | 3 | 独立格式`kb-document-conflict-v1`、verified不回退、显式estimated；模型/额度测试匹配策略、原部门共享池及错误无重试 |
| 10 固定容量边界 | 4 | 两端配置校验、完整模型请求、`Run.maxResponseBytes`、上游解码前字节限制及绝对截止；模型/传输/runner/编排边界用例 |
| 11 有限确定性支持 | 4 | `ConflictValueNormalizerTest`全角人民币、百分比/百分点、显式数量单位、公历日期、自然日/工作日与起算条件；不支持转待核实 |
| 12 有界执行及实际退出 | 4 | app scheduler预占与提交后执行、AI容量与`ConflictTransportLifetime`；调度容量、许可撤销、超时迟退、连接初始化晚到、关闭组件测试 |
| 13 用量事实独立 | 3 | runner/`ConflictSettlementService`、`SharedConflictQuota`与原Lua；已知零/未知/超预留、失败有用量、回执丢失、迟到用量转REVIEW测试 |
| 14 出站秘密及诊断隔离 | 2 | `OpenAiChatTransport`隔离地址凭据、禁重定向/重试/追踪传播；传输测试302/429/错误体不消费、用户与内部凭据不进入上游 |

### user-web-knowledge-conflicts：12需求、35场景

| 需求 | 场景数 | 实现及离线证据 |
|---|---:|---|
| 1 创建/复核/只读资格 | 3 | `ConflictCreate`合格候选、`ConflictDetail`按canReview显示表单、取消/删除独立申请；页面测试仅撤edit保留历史、读取撤权清正文及最小删除 |
| 2 明确主文档及范围 | 5 | 创建固定选择、当前发布版本/日期提示、主动确认；页面/API测试重复、自比较、第六份、来源变化原ID核对及入口零POST |
| 3 跨空间及搬迁 | 3 | `SourcePicker`当前授权候选、创建重读清旧标题并保留仍有效ID；页面测试跨空间选择、搬迁保留、撤权清除与禁止静默缩小范围 |
| 4 当前身份隔离 | 2 | `ConflictPage`复用`useReviewScope`，API捕获epoch；API/路由/页面用例覆盖匿名、改密、换号、隐藏和迟到响应 |
| 5 逐对进度与可见覆盖 | 2 | `ConflictDetail`逐对状态和可见counts；混合空成功/超限及参考撤权新投影用例 |
| 6 长文档及不完整解析 | 2 | 固定安全原因、上限说明；页面参数化测试INPUT_TOO_LARGE、OUTPUT_TRUNCATED、SNAPSHOT_TRUNCATED和OUTPUT_INVALID均不显示空成功 |
| 7 双方证据及不确定性 | 3 | 并排原始表述、数值/单位/方向、条件、逐字引用和固定版本预览；页面安全文本/表格/未知页码用例及既有office权限测试 |
| 8 来源变化独立提示 | 3 | NEEDS_RECHECK保留原来源只读、UNVERIFIABLE清空正文、主动创建新记录；页面测试原意见不抵消新鲜度，后端历史及创建测试旧记录不重置 |
| 9 本人复核显式提交 | 3 | `ReviewForm`预期修订、原因、三个决定，`commands`保留未知原载荷；API/页面测试409冲突、未知原UUID、已保存历史和无持久正文 |
| 10 创建和取消恢复 | 2 | 原命令查询、确认受理后主动匹配同UUID定位；API测试两个POST字节一致，页面测试核对零自动POST及完成先胜出 |
| 11 用量与结算未知事实 | 2 | 逐对KNOWN/UNKNOWN/NOT_INVOKED及独立结算标签，无伪总量；API大整数精确解析及未知不能为零，页面混合用量和禁提前删除 |
| 12 内容保留及浏览器隔离 | 5 | 详情和列表到期定时移除、删除确认、无正文URL/持久存储；页面/API/返回路径/故障边界测试到期、未知删除、身份清理与固定错误上报 |

## 设计与代码一致性

- app、AI及common保持现有技术分层，AI不引入数据库运行时；Java新类型使用独立import、带花括号的控制流、分行record及声明注解。公开控制器和VO/请求包含中文OpenAPI说明；实体与V47表/字段均有业务注释。
- V47人工核对：唯一创建请求摘要、每检查唯一来源/比较对、不可变追加意见、回执owner/check联合外键、正文级联清除、usage独立表和`ON DELETE RESTRICT`、永久无正文墓碑。没有执行迁移或把SQL文本断言当作真实事务证明。
- 公开Long ID及修订为十进制字符串；`versionNo`是文档内整数序号。内部`Settle`依赖执行摘要与原usage/settlement，不依赖已经清理的个人正文。
- 网关不等待五对完成，公开受理沿用普通10秒响应限时；内部期限和许可周期单独执行。新业务页面遵循既有懒加载及页面故障恢复，模拟DOM验证不代替浏览器验收。
- 验收中修正了普通整数解码、原创建定位、候选刷新保留、撤权后删除入口、列表/详情到期清理及单对上游响应上限传递；对应功能测试已列入离线范围。

## 验证执行与范围

命令、各轮结果和发布/停用/回退策略见[发布记录](../../../../docs/knowledge-conflicts-release.md)。后端主白名单250项、共享读取器及资料建议补充白名单39项通过；响应上限修复后再重跑影响范围57项通过，去重覆盖290个用例。前端主白名单177项，新增场景后功能组33项通过，去重覆盖180个用例；最终类型检查、生产静态构建和显式包体隔离通过。OpenSpec严格格式校验通过。所有计数区分重复执行，未把多轮结果相加冒充新增覆盖。

以下真实运行检查未执行，属于design D-10确定的验收范围外：PostgreSQL迁移和真实锁/事务、Redis及跨实例原子性、网络退出与跨服务撤权时限、对象存储与解析器、新上传文件全链路、供应商兼容性/tokenizer及真实模型业务效果、真实浏览器联调及部署。它们不作为新增归档前置条件。
