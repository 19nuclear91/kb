# 个人冲突检查发布与离线验收记录

记录日期：2026-12-01。变更 `knowledge-conflict-checks` 交付个人创建、逐对完整材料分析、证据核对、本人复核、取消、结算恢复和内容清理。39/39任务完成，同日同步三份主规格并[归档](../openspec/changes/archive/2026-12-01-knowledge-conflict-checks/archive-record.md)。能力默认关闭，尚未部署或执行V47。

用户操作见[使用说明](knowledge-conflicts-user-guide.md)，字段及错误见[API](knowledge-conflict-checks-api.md)，模型预算、用量和恢复规则见[分析说明](knowledge-conflict-analysis.md)。

## 发布顺序与配置

1. 保持 app/AI 的 `KB_DOCUMENT_CONFLICT_ENABLED=false`，部署包含 `V47__knowledge_conflict_checks.sql` 的兼容 app。迁移由 app 的既有 Flyway 流程负责；本交付仅提供迁移，未执行数据库操作。
2. 部署相同协议的 AI，再部署 gateway/web。公开路径为 `/api/knowledge-conflict-checks` 及子路径；网关沿用会话和当前身份检查，所有结果 `no-store`，明确拒绝 `/internal/knowledge-conflicts/**`。内部 app↔AI 调用直达配置地址。
3. app 配置 `KB_AI_BASE_URL`，AI 沿用 `KB_APP_BASE_URL`。两端配置相同的独立 `KB_DOCUMENT_CONFLICT_SECRET`（至少32个UTF-8字节），协议为 `kb-document-conflict-v1`，签名窗口默认30秒、nonce保留90秒。不得把用户 token 或 Cookie 配入内部调用。
4. 分析复用 `kb.ai.chat-model` 的服务器地址、模型、凭据及预算模式。默认 `verified` 必须有匹配 `kb-document-conflict-v1` 的预算实现，缺失时报告预算不可用；`estimated` 仅允许部署显式配置，不自动回退。完整解析快照来自既有解析发布链路；本变更不增加解析器。
5. 启用时先让兼容 AI 可接受内部协议，再启用 app。app 可先设置 `KB_DOCUMENT_CONFLICT_ACCEPTING=false` 运行原事实维护，准备开放新检查后再设为 `true`。这些是配置发布步骤，本次没有执行。

公开创建只等待受理事务，返回检查ID后浏览器读状态，故网关保留普通 app 路由的10秒响应、2秒连接超时，无需开放5分钟浏览器长请求。前端每次请求15秒截止，响应未知时核对原UUID。内部每对默认60秒、整次300秒，排队时间计入整次期限；许可默认2秒轮询。app每实例4个运行槽、16个排队槽，AI沿用8并发上限；实际底层工作退出前不释放容量。可调范围和材料上限见变更 design D-11。

## 停用、故障与回退

- 停止新建：app 设 `KB_DOCUMENT_CONFLICT_ACCEPTING=false`，保持两端 `ENABLED=true`。相同创建UUID的匹配读取、原命令核对、本人取消、个人历史及原结算维护继续可用。
- 响应丢失：查原命令回执；已确认受理的创建可用原UUID和完整原选择定位原检查。已有发送意图的执行不得重发，超期恢复只收尾原记录。不得删除发送意图、改执行UUID或清理Redis事实来“重试”。
- 费用：`UNKNOWN` 不等于零，按预留保守占额仍保留未知事实；可靠迟到统计如与已结算事实不一致，结算转 `REVIEW`。`PENDING/REVIEW` 不得伪改 `SETTLED`，不能提前删除相关内容。Redis共享token窗口60秒，原执行/结算证据24小时，证据缺失时不重复扣额。
- 保留：整体终结后180天停止内容读取；app每60秒有界清理，待结算不阻止个人内容到期。用量行独立保留，比较对外键阻止用量先于仍引用它的个人内容被删除；永久墓碑只保留请求摘要、类型、清理状态与时间。
- 回退：先停新建，等待在途执行终结并核对原结算。可先回退页面，再按兼容顺序回退服务；保留能读取、取消、结算及清理已有记录的 app/AI 版本，直至这些职责不再需要。已有个人记录期间应保持维护组件运行；直接关闭 `ENABLED` 会停止定时恢复和物理清理，不能将其当作长期停用新建的方式。保留 V47 表、永久墓碑和独立用量，不执行破坏历史的反迁移。

## 离线验证命令与结果

所有后端测试在单个 Maven reactor 中顺序构建，避免两个 reactor 共用输出目录。显式白名单已检查测试实现，使用内存仓储、事务/Redis命令/传输替身、虚拟时钟、Mock Servlet/WebFlux 请求与实际路由谓词；不启动HTTP测试服务器或外部组件。下面从仓库根目录执行（PowerShell）：

```powershell
$tests = @(
  'ConflictRequestSignatureTest', 'VersionAccessRulesTest',
  'ConflictAccessTest', 'ConflictAdmissionControllerTest', 'ConflictAdmissionQueriesTest',
  'ConflictAiClientTest', 'ConflictCheckRunnerImplTest', 'ConflictCheckSequenceTest',
  'ConflictContentServiceTest', 'ConflictCreateServiceTest', 'ConflictExecutionDispatchTest',
  'ConflictExecutionRaceTest', 'ConflictExecutionRecoveryTest', 'ConflictExecutionSchedulerTest',
  'ConflictHistoryControllerTest', 'ConflictHistoryMaterialTest', 'ConflictHistoryServiceTest',
  'ConflictInternalControllerTest', 'ConflictLifecycleControllerTest', 'ConflictPreflightServiceTest',
  'ConflictResponseFilterTest', 'ConflictReviewServiceTest', 'ConflictSettlementServiceTest',
  'ConflictSnapshotBindingTest', 'KnowledgeConflictMapperTest', 'KnowledgeConflictPropertiesTest',
  'ConflictInferenceTest', 'ConflictValueNormalizerTest', 'ConflictTransportLifetimeTest',
  'ConflictModelOutputTest', 'ConflictAnalysisModelTest', 'ConflictQuotaTest',
  'KnowledgeConflictModuleBoundaryTest', 'ChatQuotaAuditServiceTest', 'OpenAiChatTransportTest',
  'AuditSummaryProjectorTest', 'EpochSessionServiceTest', 'VersionAccessPurposeTest',
  'ConflictResponsePolicyTest', 'KnowledgeGapRouteTest', 'AuthenticationClientTest', 'SaTokenGatewayConfigTest'
) -join ','
mvn -o -pl kb-app,kb-ai,kb-gateway -am "-Dtest=$tests" '-Dsurefire.failIfNoSpecifiedTests=false' test
```

结果：common 4项、app 146项、AI 85项、gateway 15项，共250项通过，0失败、0错误、0跳过。同名测试类按各模块分别执行。Mapper只生成并核对实际BoundSql和参数绑定，不连接数据库；模块边界测试只检查类路径。迁移约束、级联清理与受限用量外键已人工核对，不以文本匹配测试替代数据库验证。

共享响应读取器及原资料建议受影响范围的补充白名单：

```powershell
mvn -o -pl kb-app,kb-ai -am '-Dtest=LimitedResponseBodyTest,SuggestionModelTest,SuggestionInferenceTest,SuggestionMaterialsTest,SuggestionRequestsTest,SuggestionInternalSecurityTest,SuggestionExecutionTest,SuggestionControllerTest,SuggestionQuotaTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

39项通过（common 3、app 20、AI 16）。新增读取器测试使用内存Subscription，覆盖累计字节上限、超限取消和固定错误，不需要Mockito或网络服务器。

核验补齐 `Run.maxResponseBytes` 后，重跑配置传递、流读取及原调用路径：

```powershell
mvn -o -pl kb-app,kb-ai -am '-Dtest=ConflictCheckRunnerImplTest,ConflictInternalControllerTest,ConflictInferenceTest,ConflictQuotaTest,ConflictModelOutputTest,ConflictAnalysisModelTest,OpenAiChatTransportTest,LimitedResponseBodyTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

57项通过（common 3、app 5、AI 49），包括新增的较小上游响应上限用例。三轮去重覆盖290个后端用例；不将重复执行计为新增覆盖。

前端在 `kb-web` 目录执行：

```powershell
npx vitest run src/knowledgeConflicts/api.test.ts src/knowledgeConflicts/pages.test.ts src/knowledgeConflicts/routes.test.ts src/routing/PageLoadBoundary.test.ts src/routing/errorSource.test.ts src/routing/lazy-routes.test.ts src/routing.test.ts src/navigation.test.ts src/session-binding.test.ts src/office/api.test.ts src/office/preview.test.ts src/reviews/lifecycle.test.ts src/documents/capabilities.test.ts src/documents/controls.test.ts src/knowledgeGaps/routes.test.ts
npm run typecheck
npm run build
npm run bundle:report -- --check-isolation
```

结果：15个文件177项通过；随后补充候选刷新保留、撤权清理、撤权后删除申请及列表到期，在修改后重跑三个 `knowledgeConflicts` 测试文件，33项通过（与前次重叠，不将两次数量相加；该轮白名单覆盖180个不同用例）。最终类型检查、Vite生产静态构建和显式 `--check-isolation` 包体隔离通过。新页面仅在导航进入时懒加载；入口、登录及文档列表不包含冲突业务实现，只共享无正文路由判定。包体临时报告随归档清理，需重现时执行上述构建及报告命令；它属于静态资源分析，不是浏览器性能测量。

前端使用jsdom和模拟API，覆盖选择上限、跨空间/搬迁、版本变化拒绝、未知命令、同UUID主动定位、取消完成竞争、精确ID/大额token、证据安全渲染、固定版本预览、编辑/阅读撤权、换号/隐藏隔离、复核冲突、到期与提前删除。通用页面故障边界测试验证只上报固定错误分类，不含正文。没有文档存在性或特定文本匹配断言测试。

OpenSpec格式检查使用 `openspec validate knowledge-conflict-checks --strict`。实际需求和场景对应关系另见变更内的实现核验报告，格式检查不等于实现验证。

## 未验证范围

2026-12-01后续循环verify修复了清理后迟到用量、结果拒绝时保留可靠统计、撤权后候选清理，以及单位/比较方向的同侧证据校验。本轮后端34+46项、前端43项定向回归通过，类型检查、构建和包体隔离通过；累计去重覆盖后端295项、前端181项。最新结论为0 CRITICAL、0 WARNING，详见[复验报告](../openspec/changes/archive/2026-12-01-knowledge-conflict-checks/verification-report-2.md)。

真实 PostgreSQL 迁移、锁/事务/约束及跨实例竞争，真实 Redis 原子脚本与故障恢复，网络关闭和撤权时限，对象存储、解析器及新上传文件链路，供应商格式/tokenizer兼容性、模型误报漏报和业务效果，真实浏览器/前后端联调及部署，均未验证。本轮离线完成不声称这些环节已验收，也不将其追加为本变更完成或归档前置条件。
