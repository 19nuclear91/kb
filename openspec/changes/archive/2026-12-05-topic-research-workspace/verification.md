# 实施与离线验证记录

归档后记：2026-12-05已完成四份主规格同步及归档，见[归档记录](archive-record.md)。下文保留实施和verify时的状态；本次临时日志、构建与包体产物已按用户要求清理，所列路径仅为历史执行位置。生产迁移与部署仍未执行。

功能实现与约定离线验证已完成。`openspec instructions apply --change topic-research-workspace --json` 返回 `state=all_done`，47/47项完成、剩余0项。仅执行任务约定的进程内单元/组件、Mock/Stub、编译和静态构建；不运行外部依赖或文档内容测试。主规格同步、归档、生产迁移及部署未执行。

## 最终结果（2026-12-05）

以下表格为实施完成时的基线。本次verify随后修复2项前端生命周期WARNING，新增4项组件竞争用例；最终前端12文件118项、Java补充白名单169项、类型检查／构建／包体隔离和OpenSpec严格校验通过。第三轮核验为0 CRITICAL／0 WARNING／0 SUGGESTION，详情及命令见[核验报告](verify-report.md)。原Java348项与本轮169项有重复，不相加为独立用例数。

| 检查 | 结果 | 证据/命令 |
| --- | --- | --- |
| Java源码与测试源码编译 | 退出0；common/app/AI/gateway及reactor依赖通过 | 根目录 `mvn -pl 'kb-common,kb-app,kb-ai,kb-gateway' -am test-compile '-DskipTests' '-Dstyle.color=never'`，日志topic-reactor-compile.log |
| Java离线白名单 | common 9、app 110、gateway 14、AI 215，共348项；失败/错误/跳过0 | 根目录 `mvn -o -pl 'kb-common,kb-app,kb-ai,kb-gateway' -am test '-Dtest=<下方白名单>' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dstyle.color=never'`，日志topic-final-java.log |
| 前端模拟DOM白名单 | 12文件114项通过，退出0 | 下方Vitest命令，日志topic-web-final.log |
| 前端类型检查 | 退出0 | kb-web内 `npm run typecheck`；静态build也再次执行vue-tsc |
| 包体工具 | 13项通过，失败/跳过0，退出0 | kb-web内 `npm run bundle:test` |
| 静态生产构建 | 退出0 | kb-web内 `npm run build`，日志topic-web-build.log |
| 静态包体隔离 | 退出0 | kb-web内 `npm run bundle:report -- --check-isolation --out .bundle-analysis/current-report.json` |
| OpenSpec格式/结构 | 退出0，变更有效 | 根目录 `openspec validate topic-research-workspace --strict`，日志topic-openspec-validation.log |
| 补丁空白检查 | 退出0 | 根目录 `git diff --check`，未发现空白错误 |

日志位于 `C:/Users/Burning/AppData/Local/Temp/opencode/`。包体报告在 `kb-web/.bundle-analysis/current-report.json`，属于本地构建产物；verify修复后重新构建，入口/登录累计gzip 138200字节，助手174682字节，专题创建155477字节、范围138954字节。专题创建表单不进入助手静态依赖；专题业务不进入入口、登录或文档列表。各场景包含共享入口，不应将场景字节相加；不代表真实网络加载耗时。

最终Java白名单（逗号连接作为 `-Dtest` 值）：

```text
TopicScopeTest,RequestSignatureTest,UsageSettlementTest,ConversationSettingsTest,VersionAccessRulesTest,TopicInputTest,TopicProtocolJsonTest,TopicConfigurationTest,TopicMapperTest,StoredTopicScopeServiceTest,CurrentTopicAccessServiceTest,TopicResourceMapperTest,TopicControllerTest,TopicCreationTest,TopicCandidatesTest,TopicDeletionTest,TopicExecutionStagesTest,TopicInternalProtocolTest,TopicSearchSqlTest,TopicSearchServiceTest,ConversationControllerTest,ConversationEnvironmentTest,ConversationIdentityAndPrivacyTest,ConversationMaintenanceTest,ConversationMappingTest,ConversationServiceTest,ConversationSessionTest,InternalConversationSecurityTest,ReviewSourceIsolationTest,TurnExecutionRevocationTest,TurnExecutionServiceTest,TurnRetrievalFailureTest,SearchServiceTest,SearchOptionMappingTest,SearchOptionExecutionTest,SearchExecutorTest,SearchExecutorRaceTest,SearchBudgetTest,ModuleBoundaryTest,ConversationAppClientTest,ConversationBudgetTest,ConversationPrivacyFilterTest,ConversationRevocationProtocolTest,ConversationSettlementTest,MultiTurnBudgetCompatibilityTest,MultiTurnChatServiceTest,MultiTurnControllerTest,MultiTurnIdentityFailureTest,MultiTurnReplayControllerTest,MultiTurnRevocationTest,MultiTurnStreamTelemetryTest,TopicConversationClientTest,TopicMultiTurnChatServiceTest,SignedTopicRetrievalClientTest,CaptureRegistryTest,CaptureSessionTest,OutputPermitServiceTest,OutputStopReporterTest,RetrievalClientTest,ChatServiceAdapterTest,ChatServiceLifecycleTest,ChatControllerTest,ChatEventCitationTest,ConversationRouteTest,TopicGatewayPolicyTest,InboundHeaderSanitizeFilterTest,SaTokenGatewayConfigTest
```

最终前端命令（kb-web内）：

```powershell
npx vitest run src/assistant/topic/api.test.ts src/assistant/topic/pages.test.ts src/assistant.test.ts src/stream.test.ts src/knowledgeGaps/feedback.test.ts src/lifecycle.test.ts src/validity/references.test.ts src/api.test.ts src/logic.test.ts src/session.test.ts src/session-binding.test.ts src/rendering-safety.test.ts
```

没有运行QuotaPrincipalClientIntegrationTest等HTTP监听测试、外部组件测试或说明文档内容断言。静态SQL审阅与替身事务不能证明PostgreSQL约束/触发器、隔离/锁、检索排名、执行计划、性能或真实模型兼容。真实数据库、Redis、对象存储、模型、解析、浏览器、SSE网络及前后端联调均未验证，不作为本次实施完成前置条件。

## 网关兼容

dev/prod实际路由配置通过进程内绑定和路径谓词验证，全部新子路径仍路由app、AI路径保留SSE参数、内部五个版本操作不公开。能力头精确透传且不补写；认证提前拒绝及413/405/429/503保持no-store。日志捕获确认不记录范围、关键词或凭据。

首轮网关测试两处失败：旧搜索日志断言与已有固定category行为不符，以及新测试未提供Sa-Token静态上下文替身。已修正断言与替身，最终14项通过。未启动网关、HTTP监听或下游服务。

app复用会话路径的统一安全异常和no-store策略，新增专题Mapper关闭SQL日志；ConversationIdentityAndPrivacyTest覆盖公开候选、范围和内部召回错误路径，TopicControllerTest覆盖MockMvc解析/方法拒绝。AI复用ConversationPrivacyFilterTest与MultiTurnStreamTelemetryTest检查的会话隐私和固定指标策略，专题错误只映射固定代码。网关的TopicGatewayPolicyTest捕获日志并检查提前拒绝和下游错误缓存头。这些证据限于进程内组件，实际代理、访问日志和追踪平台未验证。

四份规格的场景及D1–D10对应关系见[逐场景映射](traceability.md)。使用、API、运维、README和路线图为交付说明；没有对这些文档编写存在性或内容断言测试。

## 2026-12-05：协议、输入及配置

- 新增 TopicProtocol/TopicScope、枚举、公开请求/响应模型、严格输入及内部 JSON 配置；共享 ConversationSettings 绑定默认关闭的专题配置。
- 首次 common/app 编译发现 TopicInput 对 Iterator 使用 forEach，已改为 forEachRemaining；该失败不记为通过。
- 命令：`mvn -o -pl 'kb-app,kb-ai' -am test '-Dtest=TopicScopeTest,TopicInputTest,TopicProtocolJsonTest,TopicConfigurationTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dstyle.color=never'`。
- 结果：common 2 项、app 7 项，共 9 项通过，失败/错误/跳过均为 0；common/app/AI 和其 reactor 依赖的源码、测试源码编译通过。AI 此次没有匹配的测试用例，不能计为 AI 行为测试通过。
- 未启动应用、HTTP 测试服务器、数据库、Redis、模型、前端或真实浏览器。数据库约束、实际 SQL/事务、模型兼容、网络及部署仍未验证。

## 持久化与范围完整性

- V48 增加 kind、范围头/成员、不可变触发器及提交时完整性约束；已静态审阅，未执行迁移。
- 命令：`mvn -o -pl kb-app -am test '-Dtest=TopicMapperTest,StoredTopicScopeServiceTest,ConversationControllerTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dstyle.color=never'`。
- 结果：6 项通过，失败/错误/跳过均为 0。覆盖 MyBatis 绑定与模型元数据、范围缺失/顺序/摘要损坏、固定身份恢复和原会话控制器兼容；未连接数据库。

## 创建、候选、读取与删除

- 首轮命令：`mvn -o -pl kb-app -am test '-Dtest=CurrentTopicAccessServiceTest,TopicResourceMapperTest,TopicControllerTest,TopicCreationTest,TopicCandidatesTest,TurnExecutionServiceTest,ConversationServiceTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dstyle.color=never'`。28 项通过，失败/错误/跳过为 0。
- 补删除竞争后命令：`mvn -o -pl kb-app -am test '-Dtest=TopicDeletionTest,TopicCreationTest,TopicCandidatesTest,TurnExecutionServiceTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dstyle.color=never'`。16 项通过，失败/错误/跳过为 0；其中包含重复回归，不能与前次相加为独立用例数。
- MockMvc 没有监听端口；事务代理只使用内存快照管理器。成员动态变化、当前权限、并发创建/删除和迟到保存由替身验证；真实数据库隔离、锁、触发器及执行计划仍未验证。

## 限定召回与内部阶段

- 两路SQL生成与普通检索回归命令：`mvn -o -pl kb-app -am test '-Dtest=TopicSearchSqlTest,TopicSearchServiceTest,SearchServiceTest,SearchOptionMappingTest,SearchOptionExecutionTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dstyle.color=never'`。首次因测试夹具使用非法INACTIVE状态失败，改为UNINITIALIZED后12项通过。
- 阶段首轮14项中1项因Mockito重设回调触发旧回调而错误；修正为doReturn/doThrow。
- 最新命令：`mvn -o -pl kb-app -am test '-Dtest=TopicExecutionStagesTest,TopicInternalProtocolTest,InternalConversationSecurityTest,TopicDeletionTest,CurrentTopicAccessServiceTest,TopicSearchServiceTest,TopicSearchSqlTest,SearchExecutorTest,SearchExecutorRaceTest,SearchBudgetTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dstyle.color=never'`。
- 最新结果：33项通过，失败/错误/跳过为0。包括固定时钟、内存事务、签名/nonce、完整依赖、错误分块、历史搬出/撤权、删除、同会话幂等与共享执行预算；Embedding、检索Mapper和权限均为替身，SQL仅生成和绑定，没有执行。
- 日志：`C:/Users/Burning/AppData/Local/Temp/opencode/topic-app-stages.log`。另一次普通会话/删除回归19项通过；命令中InternalConversationServiceTest没有同名类，不能把该名称计为执行证据，真实签名回归为本段列出的InternalConversationSecurityTest。

## AI协议与兼容回归

- 更新重放控制器的新增参数替身及专项测试Map泛型断言后，专题专项与原预算/多轮共62项通过。
- 最新命令前缀：`mvn -o -pl kb-ai -am test`，并传 `-Dsurefire.failIfNoSpecifiedTests=false -Dstyle.color=never`。`-Dtest`明确白名单为：ConversationAppClientTest,ConversationBudgetTest,ConversationPrivacyFilterTest,ConversationRevocationProtocolTest,ConversationSettlementTest,MultiTurnBudgetCompatibilityTest,MultiTurnChatServiceTest,MultiTurnControllerTest,MultiTurnIdentityFailureTest,MultiTurnReplayControllerTest,MultiTurnRevocationTest,MultiTurnStreamTelemetryTest,TopicConversationClientTest,TopicMultiTurnChatServiceTest,SignedTopicRetrievalClientTest,CaptureRegistryTest,CaptureSessionTest,OutputPermitServiceTest,OutputStopReporterTest,RetrievalClientTest。
- 结果180项通过，失败/错误/跳过均为0，日志 `C:/Users/Burning/AppData/Local/Temp/opencode/topic-ai-regression.log`。传输均为WebClient交换函数替身，超时采用虚拟时钟；没有HTTP监听、Redis或模型请求。AI仍只通过授权app获取材料。
- 前端首次类型检查通过。首轮5文件45项回归中43项通过、2项知识缺口反馈夹具缺kind导致拒绝；已为普通会话夹具补显式CHAT，并在最终12文件114项白名单中通过。补齐组件边界测试后再次运行 `npm run typecheck`，退出0。
