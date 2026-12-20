# Spec Delta

## MODIFIED Requirements

### Requirement: 通知跳转必须保留固定业务目标

页面 SHALL 只解析白名单业务目标，在受保护文档／审核页面核对原版本与轮次，在知识问题详情核对原 gapId，在本人更新/周报页面核对原 updateId/digestId，或按答案卡提醒类型打开原复核待办、指定空间的责任人管理入口或本人变更复核清单。打开时重新核对当前资格。不能采用任意外链、令牌参数、“最新版本”、另一问题、其他周期或其他待办代替；目标失效时清理旧内容并提示核对，通知已读状态不绕过新授权，也不代表提问者确认解决或复核完成。

#### Scenario: 打开旧版回复通知
- **WHEN** 用户打开针对 V1 的回复，而文档当前为 V2
- **THEN** 进入 V1 的受保护版本上下文，不把 V2 的评论当成该回复

#### Scenario: 打开问题通知
- **WHEN** 用户点击 KNOWLEDGE_GAP 目标
- **THEN** 只打开相同 gapId 的受保护详情，重新读取当前状态，不自动标记已读、提交方案或确认解决

#### Scenario: 点击前被改派
- **WHEN** 原负责人读取通知后问题已改派，且不再有其他问题访问资格
- **THEN** 打开目标被拒绝并清理旧问题信息，不从通知恢复正文或回退其他问题

#### Scenario: 打开订阅更新或周报
- **WHEN** 用户点击 KNOWLEDGE_UPDATE 或 KNOWLEDGE_DIGEST
- **THEN** 只打开相同本人更新或周报，固定发布版本及周期重新读取，不自动已读或改为展示当前最新内容

#### Scenario: 复核提醒打开前已结案
- **WHEN** 用户打开原 taskId 的提醒时该事项已完成，同一卡片另有新待办
- **THEN** 仅按当前资格核对原事项，提示其当前状态或不可访问，不自动转到新待办、标记已读或提交复核操作

#### Scenario: 管理者打开改派入口
- **WHEN** 用户打开 ANSWER_CARD_MANAGEMENT 目标
- **THEN** 按原 spaceId 重新读取有权管理的责任人清单，不请求卡片正文或影响详情；已失去管理资格时不切换到其他空间

#### Scenario: 打开历史汇总
- **WHEN** 用户点击 ANSWER_CARD_IMPACT_LIST
- **THEN** 仅打开当前登录者的变更复核清单，重新查询可见事项，不根据通知推算条数或自动处理

### Requirement: 新通知界面必须一致声明支持问题单通知

支持答案卡变更复核的用户端 SHALL 在通知列表及可见未读数请求中同时发送 X-Kb-Notification-Contract: DOCUMENT_CHANGE_IMPACT_V1，包含原有协作、问题单、订阅发布和周报提醒。支持订阅但不支持复核的客户端继续使用 KNOWLEDGE_SUBSCRIPTIONS_V1，只支持问题的旧版继续使用 KNOWLEDGE_GAPS_V1。每个客户端使用同契约游标，不因故障去掉或降级能力头，不混用不同契约的计数与列表。账号或契约改变时清空游标、列表和计数，沿用至少 30 秒轮询、单在途和失败待确认规则。

#### Scenario: 新列表与未读数
- **WHEN** 支持订阅但不支持答案卡复核的页面及导航读取通知
- **THEN** 两者一致声明 KNOWLEDGE_SUBSCRIPTIONS_V1 并消费协作、问题和订阅来源，周报只算一条通知，缺少可靠响应显示待确认

#### Scenario: 读取失败或重新登录
- **WHEN** 能力头请求被拒绝、依赖失败或当前身份改变
- **THEN** 不切换成裸请求掩盖失败，不沿用旧游标或计数填充新身份

#### Scenario: 旧问题客户端继续运行
- **WHEN** 已部署的旧问题客户端使用 KNOWLEDGE_GAPS_V1
- **THEN** 保持已有问题及协作提醒，不接收不能解析的订阅目标，未读数也只计其支持类型

#### Scenario: 含变更复核的混合收件箱
- **WHEN** 支持复核的页面加载通知首页、续页及导航计数
- **THEN** 三者均声明 DOCUMENT_CHANGE_IMPACT_V1，保持原通知类型的显示和跳转，使用服务器给出的可见未读数，不按待办数或变更次数累加

## ADDED Requirements

### Requirement: 复核通知必须严格匹配类型和最小目标

用户端 SHALL 将 `ANSWER_CARD_IMPACT_REVIEW` 仅匹配 `kind=ANSWER_CARD_IMPACT` 与 taskId，将 `ANSWER_CARD_IMPACT_REASSIGN` 仅匹配 `kind=ANSWER_CARD_MANAGEMENT` 与 spaceId，将 `ANSWER_CARD_IMPACT_SUMMARY` 仅匹配 `kind=ANSWER_CARD_IMPACT_LIST`。两个 ID 均为规范正十进制字符串且不超过 Long.MAX_VALUE。只显示对应本地固定提示，不补查标题或数量；类型不匹配、额外字段、非法标识和未知目标按整页协议故障处理。

#### Scenario: 提示只含业务用途
- **WHEN** 一页包含三类合法的答案卡提醒
- **THEN** 分别显示“你负责的标准答案需要复核”“有标准答案需要重新指定责任人”“你负责的标准答案有历史变更待复核”，不渲染远程自由文本或加载目标正文

#### Scenario: 非法标识或混入其他目标
- **WHEN** 复核目标缺失 taskId、改派目标混入 documentId、汇总目标带 userId 或任一目标含 returnUrl
- **THEN** 不渲染或跳转该载荷，不请求其中指向的资源，不丢弃异常项后显示成功空页

#### Scenario: 显式已读与新变更并发
- **WHEN** 用户对原提醒主动标记已读，期间同一待办出现另一条新的有效提醒
- **THEN** 已读回执仅关联原 notificationId，重新读取可见未读数，不按 taskId 一并标记后来的提醒，不改变待办进度
