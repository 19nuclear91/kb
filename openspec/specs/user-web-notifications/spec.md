# user-web-notifications Specification

## Purpose

为用户提供与现有知识库会话一致的站内通知体验，通过本人列表、可见未读提示和显式已读操作返回对应业务版本，并控制后台轮询及旧身份异步结果，避免提醒被误当作审批、持续授权或可靠送达证明。

## Requirements

### Requirement: 用户端必须提供本人通知入口

用户端 SHALL 提供 `/notifications`，支持导航、直接访问、刷新及安全登录返回，不依赖 AI 开关或管理权限。身份未确认、匿名或强制改密时 MUST 不请求通知；默认登录落点仍为文档中心。

#### Scenario: 没有管理资格
- **WHEN** 普通有效用户进入通知页面且 AI 功能关闭
- **THEN** 可读取本人通知，不预取身份、部门或全局审计目录

### Requirement: 通知页必须按服务器可见列表分页

页面 SHALL 展示固定类型、创建时间、已读状态和受控打开入口，使用服务端 cursor 续页并防止重复并发读取。空集合、失败、加载及末页 MUST 分开，不显示全局或隐藏通知总数，不补查隐藏目标标题。

#### Scenario: 无数据与故障
- **WHEN** 返回合法空页，或通知读取为 503
- **THEN** 分别显示暂无可见通知与服务暂不可用，不将故障显示成全部已读

### Requirement: 未读提示必须低频且随生命周期暂停

导航 SHALL 只显示服务器确认的可见未读数。自动查询间隔 MUST 不短于 30 秒，同一标签页只允许一个在途计数请求；隐藏、离线、退出或身份未确认时停止，恢复先核对身份再刷新。失败显示状态待确认，不使用旧数字作为当前事实，不开启 WebSocket 或浏览器外部推送。

#### Scenario: 页面后台与恢复
- **WHEN** 标签页隐藏后资源被撤权，再次恢复
- **THEN** 后台无持续查询，恢复清理旧提示并在身份确认后取得当前计数

### Requirement: 已读交互必须明确且可核对

已读 SHALL 通过用户明确操作提交，点击打开不自动视为已读或已处理。发送期间互斥，成功后更新该项并刷新未读数；结果不确定时可显式重试同一幂等已读命令或重读列表，不自动重复其他业务。

#### Scenario: 已读响应丢失
- **WHEN** 标记已读已发送但响应丢失
- **THEN** 页面提示待核对，不声称审批已完成；显式重试仍针对同一 notificationId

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

### Requirement: 通知页面状态必须限制在当前身份内存

列表、目标、游标、回执和计数 SHALL 仅保留在当前会话内存；退出、账号切换、强制改密、隐藏或离开页面时清理相关受保护状态并取消请求。迟到结果 MUST 不进入新上下文；整数 ID 保持精确，文本安全显示，不持久化或向遥测发送通知内容。

#### Scenario: 切换账号后旧计数返回
- **WHEN** A 的计数或列表响应在 B 登录后返回
- **THEN** 不填充 B 的导航或通知页，不恢复 A 的已读回执与目标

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

### Requirement: 问题单通知必须严格解析最小目标与固定提示

问题单目标 SHALL 只接受 kind=KNOWLEDGE_GAP 和精确 gapId，通知类型须为服务端定义的 GAP_CREATED、GAP_RETURNED、GAP_ASSIGNED、GAP_SOLUTION_SUBMITTED、GAP_SOLUTION_REJECTED、GAP_RESOLVED、GAP_WITHDRAWN、GAP_CLOSED 之一。页面使用本地固定提示，不接收问题标题、描述、方案或任意 URL 作为提示内容。未知类型、额外目标字段和类型/目标不一致均按协议故障处理；既有文档目标结构不变。

#### Scenario: 问题通知含额外正文或外链
- **WHEN** 响应目标包含 description、documentId、returnUrl 或其他非白名单字段
- **THEN** 不渲染或导航该载荷，显示安全协议故障，不尝试宽松猜测目标

#### Scenario: 既有通知混合显示
- **WHEN** 同一页含审核、回复和问题通知
- **THEN** 每种类型分别严格匹配对应目标结构，保持原固定版本跳转和已读行为，不把问题目标误识别为审核目标

### Requirement: 订阅通知必须严格解析最小目标与固定提示

用户端 SHALL 将 SUBSCRIBED_VERSION_PUBLISHED 精确匹配 kind=KNOWLEDGE_UPDATE、updateId，将 KNOWLEDGE_WEEKLY_DIGEST 精确匹配 kind=KNOWLEDGE_DIGEST、digestId，二者 ID 为规范 UUID。只使用本地固定提示；未知类型、额外字段、非法 ID、类型与目标不匹配均作为协议故障，不猜测目标或丢弃部分项冒充完整成功。

#### Scenario: 目标夹带摘要或任意链接
- **WHEN** 更新或周报目标含 title、summary、returnUrl、documentId 等非白名单字段
- **THEN** 不渲染或导航该载荷，显示安全协议故障，不补查这些字段指向的资源

#### Scenario: 混合类型和失败
- **WHEN** 一页包含审核、评论、问题、发布及周报，其中一个目标结构非法
- **THEN** 各类型按各自合同解析，非法项使本页按协议故障处理，不靠过滤未知项伪造空页或错误未读数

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
