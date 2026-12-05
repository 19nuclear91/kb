# 专题研究工作台核验报告

归档后记：本报告保留verify结束时的结论。2026-12-05用户随后授权同步主规格及归档，已完成；本机临时日志和构建产物已清理，见[归档记录](archive-record.md)。

变更：`topic-research-workspace`；schema：`spec-driven`。依据本变更的proposal、四份规格增量、design D1–D10及47项任务，使用 `openspec-verify-change` 核验完整性、正确性和一致性。主规格同步、归档及部署不在本次操作范围内。

**最终结论（2026-12-05，第三轮）：0 CRITICAL / 0 WARNING / 0 SUGGESTION。** 两项生命周期问题已修复并验证。已达到用户要求的停止条件。

| 维度 | 最终状态 |
| --- | --- |
| 完整性 | 47/47任务完成；11/11条ADDED需求找到实现；29/29场景有实现及离线证据 |
| 正确性 | 需求实现映射与场景覆盖通过；W1、W2先由测试复现，再修复通过 |
| 一致性 | D1–D10关键决策及分层、协议、共享执行状态机一致；无未关闭问题 |

本表结论限于约定离线范围，三维核验的六项检查均已执行；真实环境验证限制单列于末尾，不计作已运行通过。

## 第一轮

任务47/47完成；四份规格包含11条ADDED需求、29个场景，无MODIFIED、REMOVED或RENAMED需求。已核对创建、范围存储、检索下推、内部协议、来源封存、AI编排、前端和网关实现及其离线测试。

发现 **0 CRITICAL、1 WARNING、0 SUGGESTION**。

### W1：历史分页未随隐藏／刷新取消，旧响应可能恢复旧正文

- 位置：`kb-web/src/assistant/ConversationContent.vue` 的 `dispose`、`refresh`、`more`。
- 原行为：分页只使用组件存活期的 `context.signal`；隐藏和删除只使结果代次失效，没有取消分页请求。刷新不会改变分页捕获的 `generation`，旧分页响应可以在刷新后重新合并，覆盖新权限投影或恢复旧正文。
- 依据：D8及任务7.5要求隐藏、删除及请求代次变化时取消请求，迟到响应不能恢复私有内容；历史读取应维持当前权限投影。
- 修复要求：为分页建立独立取消器，在资源刷新、隐藏、删除、离页时取消并解除旧分页锁；完成回调须核对其原取消器，不能改动后续请求状态。补模拟DOM竞争测试，使用忽略取消的迟到替身证明旧正文无法恢复。

W1已修复：`cancelPaging` 同步监听资源key/revision，`dispose`同步取消，`more`核对独立取消器、身份、资源修订及会话代次；旧请求的finally不能释放新请求。修复前三个测试均失败（隐藏／删除未取消、刷新后出现旧正文）；修复后12文件117项通过，日志 `topic-verify-web-before.log`、`topic-verify-web-after.log`。

## 第二轮

重新核对47项任务、11条需求及29个场景。W1关闭；发现 **0 CRITICAL、1 WARNING、0 SUGGESTION**。

### W2：隐藏时未取消待确认删除，迟到成功仍触发导航

- 位置：`kb-web/src/assistant/ConversationContent.vue` 的 `remove` 与 `dispose`。
- 原行为：删除同样只使用组件存活期取消信号；页面隐藏后迟到成功仍可发送 `deleted` 事件，使父页面跳转。
- 依据：D8及任务7.5要求隐藏时取消请求并拒绝迟到回调。
- 修复：删除使用独立取消器，在 `dispose` 中取消并清理对话框状态；成功、失败与finally均核对请求身份及认证代次。删除进行时禁用刷新，避免未确认命令与主动读取竞争。取消只停止客户端等待，不声称服务端命令已撤销。
- 修复前单项模拟DOM测试失败，17项因指定测试名未执行，不能计为通过；日志 `topic-verify-delete-before.log`。修复后证据见最终轮次。

## 需求与实现核对

| 规格／需求 | 主要实现位置 | 场景证据 |
| --- | --- | --- |
| topic-research：本人私有专题 | DefaultTopicWorkspaceService.java:112；ConversationService.java:229 | TopicCreationTest、原会话归属与内部签名测试；本人／他人2场景 |
| topic-research：跨空间或固定文档 | TopicInput.java:33；TopicScope.java:19；TopicResourceMapper.xml:16 | TopicInputTest、CurrentTopicAccessServiceTest、前端选择测试；多空间／跨空间文档／混合拒绝3场景 |
| topic-research：空间动态成员 | TopicResourceMapper.xml:5；SearchMapper.xml:122 | CurrentTopicAccessServiceTest、TopicSearchSqlTest；新增／搬出2场景 |
| topic-research：固定文档成员 | TopicResourceMapper.xml:10；SearchMapper.xml:49 | 当前成员替身及SQL生成／绑定检查；新增不扩大／当前发布2场景 |
| topic-research：范围不可变 | V48__topic_research_workspace.sql:34；TopicController.java:96；TopicScope.vue:10 | 迁移静态审阅、405控制器与新建入口组件测试；修改拒绝／新范围2场景 |
| topic-research：有界完整选择 | TopicSettings.java:17；DefaultTopicWorkspaceService.java:78 | 5/6、50/51、配置下调、原顺序与回滚测试；上限内／外2场景 |
| multi-turn-chat：持久范围限定生成 | InternalConversationService.java:101；SearchService.java:168；MultiTurnChatService.java:223 | TopicInternalProtocolTest、TopicSearchServiceTest、TopicMultiTurnChatServiceTest；匹配／夹带／空或失败3场景 |
| multi-turn-chat：完整历史资格 | TurnExecutionService.java:612、sealV2、dispatch；CurrentTopicAccessService.java:71 | TopicExecutionStagesTest、ReviewSourceIsolationTest；搬出／撤权／固定集合3场景 |
| search-filtering：LIMIT前所有分支过滤 | QueryRetrievalService.java:43；SearchMapper.xml:154、169 | TopicSearchSqlTest检查两路范围与独立ACL；TopicSearchServiceTest覆盖降级与空结果；4场景 |
| user-web-conversations：创建专题 | TopicCreateDialog.vue:67；AssistantWorkspace.vue:110 | topic/pages.test.ts模式选择、失败不导航及唯一会话地址；3场景 |
| user-web-conversations：只读范围 | TopicScope.vue:9；ConversationContent.vue:51、107 | topic/api.test.ts与pages.test.ts覆盖范围绑定、通用占位、新建及失败禁发；3场景 |

Java文件的完整相对路径和D1–D10边界对应见[场景映射](traceability.md)。SQL证据只证明生成／绑定及静态过滤位置；当前发布、权限和事务竞争的运行状态来自替身，不作为真实数据库证据。

## 第三轮与实际命令

复核修复后的 `ConversationContent.vue:74`、`:213`、`:247`，分页取消、刷新隔离、删除取消和迟到回调均符合D8；前端新增4项竞争测试，原助手停止、删除、重放和身份隔离回归仍通过。再次核对四份规格的29个场景及D1–D10映射，没有新增CRITICAL/WARNING；W1、W2均已关闭。按用户要求停止，不继续同步主规格或归档。

| 命令／检查 | 结果 |
| --- | --- |
| `openspec status --change topic-research-workspace --json` | spec-driven；规划完整 |
| `openspec instructions apply --change topic-research-workspace --json` | all_done，47/47，剩余0 |
| `openspec validate topic-research-workspace --strict` | 退出0，变更有效 |
| 下方Java离线白名单 | common 2 + app 67 + gateway 14 + AI 86 = **169项**；失败／错误／跳过0，BUILD SUCCESS |
| 下方Vitest白名单 | **12文件118项**通过；失败／跳过0，退出0 |
| `npm run typecheck` | 退出0 |
| `npm run build` | 退出0 |
| `npm run bundle:report -- --check-isolation --out .bundle-analysis/current-report.json` | 退出0，专题隔离保持成立 |
| `git diff --check` | 退出0，无空白错误 |

Java在根目录运行（仅进程内测试；Maven同时完成相关源码与测试源码编译）：

```powershell
mvn -o -pl 'kb-common,kb-app,kb-ai,kb-gateway' -am test '-Dtest=TopicScopeTest,TopicInputTest,TopicProtocolJsonTest,TopicConfigurationTest,TopicMapperTest,StoredTopicScopeServiceTest,CurrentTopicAccessServiceTest,TopicResourceMapperTest,TopicControllerTest,TopicCreationTest,TopicCandidatesTest,TopicDeletionTest,TopicExecutionStagesTest,TopicInternalProtocolTest,TopicSearchSqlTest,TopicSearchServiceTest,ConversationIdentityAndPrivacyTest,ConversationServiceTest,ReviewSourceIsolationTest,TurnExecutionRevocationTest,TurnExecutionServiceTest,TurnRetrievalFailureTest,ConversationAppClientTest,ConversationBudgetTest,ConversationPrivacyFilterTest,ConversationRevocationProtocolTest,ConversationSettlementTest,MultiTurnChatServiceTest,MultiTurnControllerTest,MultiTurnRevocationTest,MultiTurnStreamTelemetryTest,TopicConversationClientTest,TopicMultiTurnChatServiceTest,SignedTopicRetrievalClientTest,ConversationRouteTest,TopicGatewayPolicyTest,InboundHeaderSanitizeFilterTest,SaTokenGatewayConfigTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dstyle.color=never'
```

前端在kb-web运行：

```powershell
npx vitest run src/assistant/topic/api.test.ts src/assistant/topic/pages.test.ts src/assistant.test.ts src/stream.test.ts src/knowledgeGaps/feedback.test.ts src/lifecycle.test.ts src/validity/references.test.ts src/api.test.ts src/logic.test.ts src/session.test.ts src/session-binding.test.ts src/rendering-safety.test.ts
```

日志统一位于 `C:/Users/Burning/AppData/Local/Temp/opencode/`：`topic-verify-java.log`、`topic-verify-web-final.log`、`topic-verify-final-typecheck.log`、`topic-verify-final-build.log`、`topic-verify-final-bundle-report.log`、`topic-verify-openspec.log`。这些为本机执行记录，不纳入源码。此前实施阶段的348项Java白名单和13项包体工具测试仍作为未修改后端及报告工具的补充证据，本轮不重复累加为独立用例。

本机OpenSpec CLI无独立 `verify` 子命令；本报告的verify指 `openspec-verify-change` 技能执行的完整性、正确性与一致性审查。CLI的严格校验只证明规划格式／结构有效，不代替实现核验。

## 验证边界

本次仅使用源码／SQL静态审阅、已有进程内测试证据、Mock/Stub、模拟DOM、编译和静态构建。真实数据库迁移、触发器／约束／锁、SQL排名和性能、Redis、模型、解析、对象存储、HTTP监听、浏览器及前后端联调均未验证。这些项目依照已确认的D10排除，不新增为完成或归档前置条件。没有对说明文档编写内容或存在性断言测试。
