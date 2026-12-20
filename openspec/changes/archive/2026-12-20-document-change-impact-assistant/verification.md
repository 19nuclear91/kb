# 标准答案卡变更影响复核：离线验证记录

**2026-12-20 · `document-change-impact-assistant` · `spec-driven`**

归档前 OpenSpec 返回 `all_done`，实施清单 **59/59**。本次交付仅覆盖标准答案卡。已完成约定的独立进程内回归、编译、构建、静态审阅与严格校验。2026-12-20 同步六份主规格，全部 91 份主规格通过严格校验后归档。V50 未执行，尚未部署。

## OpenSpec Verify 复核结论

| 维度 | 最终核验结果 |
| --- | --- |
| 完整性 | 59/59 项任务已完成，无不可读的跟踪文件；六份规格共 25 项新增、7 项修改，无移除或重命名。 |
| 正确性 | 32/32 项需求已定位到实现；逐项核对 112 个场景的处理分支及离线测试证据。场景数与测试用例数分别统计。 |
| 一致性 | 按设计第 1–9 节核对顺序、关系约束、事务、状态、初始化、读取、通知、页面边界和观测；复查 Java 分层、依赖注入、接口模型与前端既有协议。 |

最终分级：**CRITICAL 0，WARNING 0，SUGGESTION 0**。结论限于下列离线范围。

### 各轮发现与处置

1. **首轮**：本人清单向仅具审核资格者开放，固定详情缺责任人、日期对照与解决修订展示状态，历史页没有固定待办身份，待审来源变化时页面仍可尝试批准；已读前已提交的迟到事件可能重复提醒。已分别收紧授权、补齐投影和协议校验、保护首次已读位置，并保留 `NO_SOURCE` 责任人的提醒资格。修复期间尝试给旧工作区加字段及显式重读，导致类型检查失败和多读一次；已撤去该尝试，使用原工作区来源事实和固定待办查询，定向 96 项及类型检查复跑通过。
2. **修复后复核**：指定空间管理页缺少响应归属与换号检查，通知来源模型和目标构造校验不完整，阶段错误指标不足，实时分页误用卡片 ID。已增加空间错配、失权及迟到清理、四来源互斥和四档显式类型选择，修复采样类型转换，改用原发布修订 ID 续页且批内按卡片 ID 加锁。补充跨人、跨版本、跨条件及重复边界测试；修订顺序与卡片顺序相反时也能继续处理下一批。
3. **交付证据复核**：原网关白名单仅覆盖路由与缓存，缺少新契约头的直接透传验证。已用模拟交换对象验证列表及计数均原样透传合法头、拒绝重复头，并保留 `no-store`。修正运维、API、提醒和用户说明中的旧描述。
4. **最终复核**：重新读取 OpenSpec 状态与任务进度，按下表将六份增量规格与修复后的实现和回归结果逐项对照。未发现仍需修复的问题。

## 结果与范围

| 检查 | 结果 | 验证内容 |
| --- | --- | --- |
| Java 全模块测试编译 | 通过 | 离线编译生产代码和测试代码 |
| `kb-common` | 184 项通过 | 公共规则、Java 源码规范和兼容性 |
| `kb-app` | 43 个测试类，287 项通过 | 发布、更正、卡片工作流、影响分析、初始化、资格与查询、通知、订阅、模块边界 |
| `kb-worker` | 5 项通过 | 模拟自动发布、回滚和重试路径 |
| `kb-gateway` | 12 项通过 | 模拟路由、新旧能力头、响应策略和缓存控制 |
| `kb-web` | 162 个文件，1857 项通过 | Vitest、模拟接口及模拟 DOM；类型检查和生产构建通过 |
| 包体工具 | 13 项通过，隔离检查通过 | 入口、登录、文档列表、管理与普通页面的静态依赖边界 |
| OpenSpec 与 Git | 通过 | `openspec validate document-change-impact-assistant --type change --strict`、`git diff --check` |

Java 各模块统计来自本轮独立运行的最终日志，合计 488 项，失败、错误及跳过均为 0。定向复跑与最终白名单有重叠，不重复累计。

**执行偏差**：扩大回归清单时两次按类运行 `GapNotificationDerivationTest`，误带入既有的 `mapperIsIndependentBoundedAndCannotWriteSourceStateOrReadBody`，其中对生成的 SQL 有文本包含断言。这两次结果均未计入验收。最终按方法仅选择该类的重复投递行为用例，重跑后在日志中确认该类只执行 1 项。没有执行数据库语句，也未新增 SQL 文本断言或运行说明文档内容测试。

## 六份增量规格

下表按各规格内的需求顺序列出实现位置。Java 类位于 `kb-app/src/main/java/com/zhishiku/kb/app`，XML 位于 `kb-app/src/main/resources/mapper`，前端位于 `kb-web/src`；迁移简称 V50。测试证据见后表。

| 规格（需求 / 场景） | 实现位置与核验要点 |
| --- | --- |
| `document-change-impact`（10 / 32） | 固定依据、幂等合并：`V50__document_change_impact.sql:48–126,190–333`、`answercard/AnswerCardImpactWorkMapper.xml:605–718`；进度与结案：`answercard/AnswerCardImpactQueryMapper.xml:47–133`、`answercard/AnswerCardMapper.xml:191–229`；延迟及恢复：`AnswerCardImpactTransaction.java:126–187`；反查、详情和历史：`AnswerCardImpactReadServiceImpl.java:72–223,262–336`；存量核对与全局进度：`AnswerCardImpactWorkMapper.xml:33–267`、`AnswerCardImpactReadServiceImpl.java:226–243`；有界输入与错误：`AnswerCardController.java:67–163`、`AnswerCardImpactInput.java:17–42`、`AnswerCardAdvice.java:27–56`。 |
| `answer-cards`（4 / 15） | 既有分页和历史：`answercard/AnswerCardQueryMapper.xml:124–178`；本人未结与结案归属：`AnswerCardImpactReadServiceImpl.java:52–69`、`AnswerCardImpactQueryMapper.xml:153–166`；换人、冻结、独立决定及批准原子性：`AnswerCardWriteServiceImpl.java:61–104,157–200,259–325,353–410,420–469`。 |
| `user-notifications`（7 / 28） | 来源、当前可见性、目标与兼容：`UserNotificationMapper.xml:118–234,311–335`、`NotificationTarget.java:56–76`、`NotificationTargetJson.java:23–106`、`UserNotificationService.java:57–159`；日常、改派和汇总：`AnswerCardImpactWorkMapper.xml:209–256,287–412,513–550,721–760`、`V50__document_change_impact.sql:444–558`。 |
| `user-web-answer-cards`（5 / 14） | 本人清单：`answerCards/ImpactList.vue:18–77`；待办、历史、换版对比及日期：`pages/AnswerCardImpactTaskPage.vue:27–136`；操作与改派：`pages/AnswerCardWorkspacePage.vue:27–95,111–132`、`pages/AnswerCardManagementPage.vue:21–55`；隔离与异常：`answerCards/impactApi.ts:14–57`、`answerCards/impactProtocol.ts:64–175`。 |
| `user-web-documents`（3 / 9） | 已选发布版本与按需入口：`pages/DocumentDetail.vue:84–104,217–230`；可见统计、覆盖与筛选：`answerCards/ImpactList.vue:18–77`；切换目标、故障与 404 后重查：`pages/AnswerCardImpactTaskPage.vue:27–64`。 |
| `user-web-notifications`（3 / 14） | 固定跳转：`notifications/NotificationTargetPanel.vue:19–50`、`routing/routes.ts:40–43`；能力声明、轮询和会话切换：`notifications/api.ts:16–17,114–130`、`notifications/unreadPoller.ts:4–129`；精确目标、提示和已读：`notifications/api.ts:27–34,56–103,132–139`。 |

调度与采样另见 `AnswerCardImpactProperties.java:14–50`、`AnswerCardImpactAnalysisService.java:27–122`、`AnswerCardImpactMetrics.java:20–96` 和 `AnswerCardImpactWorkMapper.xml:435–460`。`AnswerCardImpactSchedulingTest`、`AnswerCardImpactMetricsTest` 和 `AnswerCardSourceMappingTest` 分别覆盖开关组合、五类失败、采样失败保留值和无连接投影。

| 规格 | 已覆盖场景与主要证据 |
| --- | --- |
| `document-change-impact` | `AnswerCardImpactLifecycleTest`、`AnswerCardImpactAnalysisTest`、`AnswerCardImpactBootstrapTest`：相同时间与非连续位置、`(L,U]`、一文多卡和多来源合并、未绑定版本、日期修订、锁卡前批准、跨页中断、失租接管、迟到补录、V1→V5 存量与 V6 实时两种顺序、失败分类和恢复。`AnswerCardImpactVisibilityTest` 验证授权范围、按固定目标去重计数、历史分页和撤权。 |
| `answer-cards` | `AnswerCardWorkflowTest`、`AnswerCardReadServiceTest`、`AnswerCardAccessTest`、`AnswerCardRulesTest`：首发和后续批准、任职变更、周期基准、冻结轮次、独立审核、回执重放、结案确认失败回滚、未来生效和旧 `attention`。影响查询按发布修订判断责任资格，再独立检查候选和审核历史。 |
| `user-notifications` | `AnswerCardImpactDeliveryTest`、通知模型、契约、控制器和收件箱测试：4/12/14/17 类、来源互斥、当前任职、连续未读合并、已读后新轮次、旧回执、失格改派、管理者分批、36 项一次汇总、原成员失效、空汇总抑制、提交结果未知和重试。 |
| `user-web-answer-cards` | `impactApi.test.ts`、`impactPages.test.ts`、`pages.test.ts` 及工作区测试：本人清单、固定待办、冻结轮次来源变化提示、原件及版本比较、适用期历史、管理入口、已结案对照、迟到响应和离页清理。 |
| `user-web-documents` | `document-detail-impact.test.ts` 与影响组件测试：固定版本、按需加载、命中类型、覆盖未完成、可见计数、状态筛选、空结果、失权及故障隔离。 |
| `user-web-notifications` | 通知协议、页面、目标与路由测试：`DOCUMENT_CHANGE_IMPACT_V1`、精确字符串 ID、固定站内目标、混合收件箱、显式已读、轮询和会话切换。 |

## 跨阶段验证与修正

1. `ImpactMemory` 用可控时间和模拟来源事实驱动实际分析事务、资格复查和通知服务。连续发布 V2、V3，期间更正原版本，先处理两次发布；转交后驳回、重审、批准，再补录更正。验证原待办保留三项变化和原批准证据，旧提醒退出；V4 只影响新修订并产生新待办。
2. 36 张历史卡片在扫描期间发生新发布。验证同一批次每人一条汇总、实时提醒独立、登记完成前不派生汇总、首次已读保持、结果未知后重试不重复、撤权或原成员全部转交后不再可见。单项提醒先锁卡片和待办，再以新语句复核租约及资格；汇总按原成员快照过滤。
3. `NO_SOURCE` 仅在合格责任人的待办已有影响后保存的完整候选、明确选择来源，且所有所选文档均无可用当前正式版本或与候选从北京时间当天起没有相交日期时成立。单份来源仍有可用日期就不推断无依据；送审与批准另核全部来源的共同适用期。跨日、替代依据恢复、普通查看者失权和依赖故障分别验证。
4. 无连接映射曾发现跨 Mapper 的嵌套片段未限定命名空间，以及旧问题通知的模拟结果缺少第四来源空列。已修复并复跑；缺席的嵌套来源统一返回空值，避免 MyBatis 将 `false` 误映射为独立来源。读服务按同次主体复核本页来源，所查版本单独返回 `matchedChangeTypes`，可读冻结轮次返回 `reviewSourceChanged`。

## 复现命令

Windows PowerShell，在仓库根目录分别执行。以下三条按变更名查询或校验的 OpenSpec 命令仅适用于归档前，归档后可用 `openspec validate --specs --strict` 校验主规格。临时日志已清理，重新运行时需确保日志目录存在。

```powershell
mvn -o test-compile -DskipTests '-Dstyle.color=never' -l "$env:TEMP\opencode\impact-verify-compile.log"
mvn -o -pl kb-common test '-Dstyle.color=never' -l "$env:TEMP\opencode\impact-loop-common.log"
mvn -o -pl kb-app -am test '-Dtest=AutoPublicationServiceTest,ReviewApprovalServiceTest,ApplicabilityWriteServiceTest,QueryCursorTest,AnswerCardImpactAnalysisTest,AnswerCardImpactBootstrapTest,AnswerCardImpactSchedulingTest,AnswerCardImpactNotificationTest,AnswerCardImpactNotificationTargetsTest,AnswerCardImpactMetricsTest,AnswerCardImpactLifecycleTest,AnswerCardImpactVisibilityTest,AnswerCardImpactDeliveryTest,AnswerCardSourceMappingTest,AnswerCardImpactReadServiceTest,AnswerCardReadServiceTest,AnswerCardWorkflowTest,AnswerCardControllerTest,AnswerCardAccessTest,AnswerCardRulesTest,SubscriptionWorkflowTest,SubscriptionReadTest,SubscriptionAccessTest,SubscriptionMappingTest,SubscriptionControllerTest,KnowledgeSubscriptionSchedulingTest,NotificationModelTest,KnowledgeNotificationTest,NotificationMappingTest,NotificationControllerTest,NotificationContractTest,UserNotificationServiceTest,GapNotificationVisibilityTest,PermissionServiceTest,ReviewPermissionScopeTest,ModuleBoundaryTest,ReviewNotificationContractTest,ReviewNotificationVisibilityTest,CommentNotificationContractTest,GapNotificationDerivationTest#duplicateDeliveryKeepsNotificationIdentityTimeAndFirstRead,GapNotificationTargetTest,NotificationRetryTest,NotificationLeaseTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dstyle.color=never' -l "$env:TEMP\opencode\impact-verify-app-whitelist.log"
mvn -o -pl kb-worker -am test '-Dtest=VersionedChunkPublicationTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dstyle.color=never' -l "$env:TEMP\opencode\impact-loop-worker.log"
mvn -o -pl kb-gateway -am test '-Dtest=NotificationRouteTest,NotificationResponsePolicyTest,AnswerCardResponsePolicyTest,KnowledgeGapRouteTest,KnowledgeGapResponsePolicyTest,KnowledgeSubscriptionResponsePolicyTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dstyle.color=never' -l "$env:TEMP\opencode\impact-verify-gateway-whitelist.log"
openspec status --change document-change-impact-assistant --json
openspec instructions apply --change document-change-impact-assistant --json
openspec validate document-change-impact-assistant --type change --strict
git diff --check
```

在 `kb-web` 目录分别执行：

```powershell
npm test -- run
npm run typecheck
npm run build
npm run bundle:test
npm run bundle:report -- --check-isolation
```

## 静态审阅及未验证风险

- V50 通过 `pglast.parse_sql` 外层语法解析（166 条语句）和逐函数 `parse_plpgsql` 语法解析（9 个函数）。已核对 V39/V44/V45 的关联字段、原修订区间、结案对照和首次已读位置保护。未执行 Flyway 或任何 SQL。
- MyBatis 无连接检查覆盖 XML 加载、引用展开、参数绑定与模拟结果行。另用 MyBatis `getBoundSql` 展开 `AnswerCardMapper`、`AnswerCardImpactQueryMapper`、`AnswerCardImpactWorkMapper` 和 `UserNotificationMapper`，以 PostgreSQL 参数占位符代替 JDBC 占位符后做语法解析。89 个映射语句共 97 种不同展开结果通过，含有无游标、状态、空间和不同通知类型集合的代表性组合。
- 内存仓储模拟数据库负责的筛选、合并、约束和交错顺序；服务调用与事务替身可验证进程内行为。真实对象引用、外键、延迟触发器、事务快照、行锁竞争、`SKIP LOCKED`、异常回滚、执行计划与大数据量性能仍须在隔离环境验证。
- 未启动应用、HTTP 服务、真实浏览器、数据库、Redis、对象存储、Docker 或模型服务。未进行前后端或跨服务联调及部署。上线前按[运维手册](../../../../docs/document-change-impact-operations.md)核对迁移编号、协调升级、恢复及止损条件。
