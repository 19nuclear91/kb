# 规格场景与离线证据

实现位置均相对仓库根目录。此表描述进程内或静态证据，不代表真实数据库、模型、网络或浏览器运行已验证。命令、测试数量和失败修正见 [verification.md](verification.md)。

## topic-research

| 场景 | 实现 | 离线证据 |
| --- | --- | --- |
| 本人读取专题 | app DefaultTopicWorkspaceService.scope 与原 ConversationService | TopicCreationTest、TopicControllerTest |
| 他人尝试读取专题 | 所属用户与删除状态检查，无管理员旁路 | TopicCreationTest、TopicInternalProtocolTest、原 ConversationServiceTest |
| 选择多个空间 | TopicInput、TopicScope、TopicCreateDialog | TopicInputTest、TopicScopeTest、topic/pages.test.ts |
| 选择跨空间文档 | TopicResourceMapper 候选与 DOCUMENTS 范围 | TopicResourceMapperTest、CurrentTopicAccessServiceTest、topic/pages.test.ts |
| 创建时混用范围类型 | TopicInput严格字段集合与互斥类型 | TopicInputTest |
| 选定空间后新增文档 | SQL按当前d.space_id约束，不展开空间文档快照 | CurrentTopicAccessServiceTest、TopicSearchSqlTest；真实SQL未执行 |
| 文档离开所选空间 | 当前成员与授权交集，空间归档/文档删除排除 | CurrentTopicAccessServiceTest、TopicExecutionStagesTest |
| 选定文档后同空间新增资料 | DOCUMENTS只约束固定d.id集合 | CurrentTopicAccessServiceTest、TopicSearchSqlTest |
| 显式选中文档发布新版本 | searchableChunkPredicate按当前发布分块召回，历史不改写 | TopicSearchSqlTest、TopicSearchServiceTest、TopicExecutionStagesTest；版本事实由替身提供 |
| 尝试修改已有专题范围 | 无更新API/Mapper；V48不可变触发器 | TopicControllerTest的405、TopicMapperTest；触发器仅静态审阅 |
| 以新范围开始研究 | 新建专题唯一会话ID，不复制旧历史 | topic/pages.test.ts、TopicCreationTest |
| 选择范围超过上限 | 5/50硬上限与有效配置上限分开 | TopicInputTest、TopicScopeTest、TopicConfigurationTest、TopicCreationTest、topic/pages.test.ts |
| 范围处于上限内 | 有序成员、确定性摘要与完整事务创建 | StoredTopicScopeServiceTest、TopicMapperTest、TopicCreationTest、topic/api.test.ts |

## multi-turn-chat

| 场景 | 实现 | 离线证据 |
| --- | --- | --- |
| 专题范围内有匹配资料 | check/begin/prepare-v2 → retrieve-topic-v1 → seal-v2/dispatch | TopicInternalProtocolTest、TopicSearchServiceTest、TopicMultiTurnChatServiceTest |
| 客户端尝试改变范围 | 公开轮次仍严格只有原三个字段，内部不接受空间/文档数组 | MultiTurnControllerTest、TopicInternalProtocolTest、stream.test.ts |
| 范围内合法无结果或检索失败 | 空结果完整协议；失败沿用FAILED与原结算，无普通搜索回退 | TopicSearchServiceTest、SignedTopicRetrievalClientTest、TopicMultiTurnChatServiceTest、TurnRetrievalFailureTest |
| 空间成员变化使历史来源离开范围 | prepare/topicQuery/seal/dispatch重核；历史显示单独按权限 | TopicExecutionStagesTest、CurrentTopicAccessServiceTest |
| 历史来源失去当前读取资格 | 完整来源整体屏蔽，MODEL空依赖拒绝 | TopicExecutionStagesTest、ConversationServiceTest、ReviewSourceIsolationTest |
| 显式文档仍在固定集合 | 保留原SourceKey版本，按实际预算输入封存 | CurrentTopicAccessServiceTest、TopicExecutionStagesTest、TopicMultiTurnChatServiceTest、ConversationBudgetTest |

## search-filtering

| 场景 | 实现 | 离线证据 |
| --- | --- | --- |
| 多空间专题检索 | TopicSearchScope独立传递，两路LIMIT前AND所选空间 | TopicSearchSqlTest、TopicSearchServiceTest |
| 跨空间显式文档集合检索 | 同一集合IN d.id，与PermissionScope及ACL独立相交 | TopicSearchSqlTest、CurrentTopicAccessServiceTest |
| 范围中的文档被撤权或归档 | 共用searchableChunkPredicate和当前成员检查 | TopicResourceMapperTest、CurrentTopicAccessServiceTest、TopicExecutionStagesTest |
| 范围内无可见匹配 | 完整空hits与当前协议身份，不移除条件 | TopicSearchServiceTest、SignedTopicRetrievalClientTest |

以上SQL证据只覆盖MyBatis语句生成、参数绑定与静态位置审阅，不证明真实候选排名、执行计划或性能。

## user-web-conversations

| 场景 | 实现 | 离线证据 |
| --- | --- | --- |
| 创建跨空间专题 | TopicCreateDialog空间模式，原assistant唯一会话路由 | topic/pages.test.ts、TopicCreationTest |
| 创建显式文档专题 | 跨空间候选、有序文档选择、互斥模式 | topic/pages.test.ts、topic/api.test.ts |
| 服务端拒绝范围 | 失败不导航/部分创建；未知结果锁定原意图 | topic/pages.test.ts、TopicCreationTest、TopicControllerTest |
| 查看专题范围 | 显式kind、版本/会话绑定、服务端获准名称与通用占位 | topic/api.test.ts、topic/pages.test.ts、CurrentTopicAccessServiceTest |
| 用户想更换研究范围 | “以新范围创建专题”触发全新表单 | topic/pages.test.ts |
| 专题配置读取失败 | 清理旧范围并禁用发送，不调用普通助手替代 | topic/pages.test.ts、assistant.test.ts |

## D1–D10补充边界

| 设计 | 关键实现与证据 |
| --- | --- |
| D1 | V48表、不可变kind与延迟完整性约束静态审阅；TopicMapperTest验证类型映射与注册 |
| D2 | TopicInputTest严格输入/16KiB/大ID；TopicScopeTest及前端5/50边界 |
| D3 | TopicControllerTest与TopicCreationTest本人投影；TopicCandidatesTest游标条件和容量；当前名字不缓存 |
| D4 | TopicCreationTest内存事务并发与回滚、TopicDeletionTest墓碑/迟到写入/结算；不声称数据库锁已验证 |
| D5 | TopicInternalProtocolTest真实签名计算配内存nonce；旧操作拒绝；TopicConversationClientTest损坏协议拒绝 |
| D6 | TopicSearchSqlTest、TopicSearchServiceTest范围和降级；SignedTopicRetrievalClientTest独立10秒/字节/取消；SearchExecutorTest/RaceTest/BudgetTest共享截止 |
| D7 | TopicExecutionStagesTest阶段变化、完整依赖、固定V1；TopicMultiTurnChatServiceTest预算选择与NOT_INVOKED/UNKNOWN；原身份撤销白名单 |
| D8 | topic/api.test.ts、topic/pages.test.ts、assistant.test.ts、stream.test.ts及session/lifecycle白名单；静态typecheck/build/bundle隔离 |
| D9 | 新类按controller/service/impl/mapper/domain分层；Mapper注册测试；TurnExecutionService和MultiTurnChatService改为单一构造器注入，保留进程内测试装配 |
| D10 | 仅离线白名单及构建；无文档内容断言、应用启动、HTTP监听、真实浏览器或外部服务；生产迁移/部署/主规格同步/归档未执行 |

## verify补充的生命周期竞争证据

`topic/pages.test.ts` 新增隐藏／删除时取消历史分页、刷新后拒绝旧分页覆盖新权限投影、旧分页finally不能释放新分页、隐藏时取消待确认删除并拒绝迟到导航。`ConversationContent.vue` 对分页和删除分别保存取消器，以请求身份、资源修订和认证代次阻止旧回调恢复页面。修复前失败与修复后结果见[核验报告](verify-report.md)。
