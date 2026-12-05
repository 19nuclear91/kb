# search-filtering Specification

## Purpose

为全文与向量混合检索提供一致的文档元数据筛选和受保护的候选目录，使用户能够缩小检索范围，同时保持当前权限、发布版本、相关性排序及降级结果的语义，并明确候选展示与实际关键词命中的区别。

## Requirements

### Requirement: 搜索必须接受可选组合条件并兼容合法无筛选调用

`POST /api/search` SHALL 在 query、candidates、topK 之外接受 spaceId、categoryId、uncategorized、tagIds、fileType、updatedFrom、updatedTo。query 仍必须非空；条件全部按 AND 组合。成功沿用 R 包装的有序分块数组、固定版本引用及数量默认值，不提供 total 或结果分页。省略筛选时 SHALL 按原规则搜索全部当前可见已发布内容，包括合法文档例外；AI 原有无筛选调用继续兼容。

#### Scenario: 关键词和多个条件同时提交
- **WHEN** 用户提交关键词、空间 A、PDF 类型以及两个标签
- **THEN** 只返回该用户当前可检索且同时满足空间、类型和两个标签的分块，并按既有相关性流程排序

#### Scenario: 旧版合法请求
- **WHEN** 调用方只提交合法 query，或另带合法 candidates、topK
- **THEN** 保持原数量默认值和成功数组结构，不要求新增筛选字段或协议请求头

#### Scenario: 只提交筛选条件
- **WHEN** 请求没有合法非空 query，即使其他筛选条件合法
- **THEN** 返回 400，不执行无关键词的文档浏览查询

### Requirement: 筛选字段必须精确解码并拒绝歧义

spaceId、categoryId SHALL 为 1 至 Long.MAX_VALUE 的 JSON 整数，省略或 null 表示不限制；uncategorized 省略为 false，提供时必须为布尔值。tagIds 省略为不限，提供时必须为至多 20 个不重复正整数的数组，空数组不限。fileType、updatedFrom、updatedTo 省略为不限，提供时必须为合法非空字符串。非法类型、溢出、未知或重复字段、尾随 JSON、分类与未分类冲突均 MUST 返回 400，不忽略、截断或强制转换条件。

#### Scenario: 数字类型和重复标签非法
- **WHEN** spaceId 为字符串、小数或溢出整数，tagIds 含重复项、非整数或超过 20 项
- **THEN** 返回 400，且不调用 Embedding、rerank 或数据库召回

#### Scenario: 空值与省略有明确区别
- **WHEN** 请求省略筛选或仅提交 spaceId=null、categoryId=null、uncategorized=false、tagIds=[]
- **THEN** 视为无筛选；若 tagIds、uncategorized、fileType 或任一时间字段显式为 null 则返回 400

#### Scenario: 拼错字段或同时选择两种分类方式
- **WHEN** 请求包含未知字段、重复 JSON 属性、尾随第二个 JSON 值，或 categoryId 非空且 uncategorized=true
- **THEN** 返回 400，不以部分可识别条件执行搜索

### Requirement: 分类和标签筛选必须以当前身份关系执行

categoryId SHALL 包含该分类及全部后代直接关联的文档，并要求分类属于文档当前空间；uncategorized=true 仅匹配无分类文档。非空 tagIds SHALL 全部匹配，按稳定 ID 而非名称判断；停用标签已有关系仍可匹配。合法但不存在、不可见或与所选空间不相容的分类和标签 MUST 得到空结果，不移除条件或暴露目录存在性。categoryId 可独立提交，页面选择仍先确定空间。

#### Scenario: 父分类与标签交集
- **WHEN** 文档甲在父分类的后代并同时具备标签 A、B，文档乙只有 A
- **THEN** 在其他权限及关键词条件满足时甲可命中，乙不能以任一标签匹配进入结果

#### Scenario: 分类与空间不匹配
- **WHEN** 提交的 categoryId 属于空间 B，但请求限定空间 A
- **THEN** 返回合法空数组，不转为只按空间或只按分类检索

#### Scenario: 停用或改名标签
- **WHEN** 文档已有标签被停用或改名，用户按该 tagId 搜索
- **THEN** 仍按当前关联匹配，名称变化与停用不移除已有关系

### Requirement: 文件类型必须取当前发布版本

fileType SHALL 接受 PDF、TXT、MARKDOWN、WORD、EXCEL、POWERPOINT、OTHER，判定规则与文档中心的当前发布版本一致，依据存储的文件名和 MIME；未知或不一致类型为 OTHER。全文检索 MUST 仅处理已发布当前版本，不接受 UNPUBLISHED，不使用最高版本号或未发布候选文件类型。

#### Scenario: 新候选与已发布文件格式不同
- **WHEN** 当前发布 V1 是 PDF，待审 V2 是 Word，用户筛选 PDF 或 WORD
- **THEN** V1 可以参与 PDF 检索，V2 不参与检索，该文档不因 V2 的格式匹配 WORD

#### Scenario: 请求未发布类型
- **WHEN** fileType=UNPUBLISHED 或未知类型
- **THEN** 返回 400，不将未发布内容纳入全文检索

### Requirement: 更新时间与分类标签必须反映当前文档资料

updatedFrom、updatedTo SHALL 为带时区的合法时间，分别表示含起点、不含终点；同时存在时起点必须早于终点。时间筛选使用文档最近更新时间，沿用资料修改、发布及既有更新时间变化的口径。分类、标签和更新时间使用检索时的当前文档资料；资料修改、分类树移动或文档搬迁在下一次搜索生效，不要求重新解析或重建向量。

#### Scenario: 时间端点
- **WHEN** 文档更新时间恰好等于起点或终点
- **THEN** 等于起点可以匹配，等于终点不匹配；无时区或反向范围返回 400

#### Scenario: 修改资料但文件版本未变
- **WHEN** 已发布 V1 的文档调整标签、分类或所属空间后再次搜索
- **THEN** 按新资料筛选，返回的文件版本仍是 V1，不将资料变化解释成新文件发布

### Requirement: 两路候选截取与降级必须保留同一筛选范围

系统 MUST 在每路候选数量截取前应用全部筛选以及当前 ACL、密级、空间归档、发布状态和版本约束，不以取出全局 topK 后再过滤代替。筛选不能替代或改写服务端授权范围；多个标签与多个授权命中不复制分块。Embedding 不可用或维护时的 BM25，以及 rerank 回退的原候选 SHALL 继续满足全部条件；失败不得通过去掉条件重试来伪造成功。

#### Scenario: 高排名的范围外材料占满候选
- **WHEN** 未筛选的高分材料均来自其他空间，而限定空间内存在较低全局排名的相关材料
- **THEN** 范围外材料不占用各路候选截取预算，限定范围内材料可参与召回

#### Scenario: 向量或重排阶段降级
- **WHEN** 同一带标签与时间条件的请求发生 Embedding 超时、profile 变化或 rerank 故障
- **THEN** 所有成功返回的材料仍满足该组条件；不会放宽为无筛选结果

#### Scenario: 只有文档例外授权
- **WHEN** 用户没有所属空间的整体 view，但对其中一篇已发布文档有合法 view 例外且密级足够
- **THEN** 不限定空间的搜索可以返回该文档，空间筛选也不能让其他无权文档进入结果

### Requirement: 搜索候选必须以当前可检索已发布内容为依据

搜索专用分类、标签候选 SHALL 仅由当前用户可检索的已发布文档生成：空间未归档、ACL 与密级通过、文档具有当前发布版本及可参与检索的该版本分块。未发布候选访问资格、空间管理资格或旧目录快照不能扩大范围。维护时可参与授权 BM25 的文档仍贡献候选。候选不依赖当前关键词或其他组合条件的实际命中，不返回命中计数，也不保证选中后必有结果。

#### Scenario: 标签只用于首版待审文档
- **WHEN** 某标签只关联尚无已发布版本的文档，即使用户可查看待审首版
- **THEN** 搜索标签候选不展示它；文档中心自己的候选语义保持原有约定

#### Scenario: 已有发布版并另有待审新版
- **WHEN** 文档 V1 已发布且当前可检索，V2 待审
- **THEN** 该文档当前分类和标签可以贡献搜索候选，不按 V2 文件类型或审核状态替换 V1

#### Scenario: 维护或当前版没有分块
- **WHEN** Embedding 维护使向量分支停用，或某已发布当前版本没有任何可检索分块
- **THEN** 前者仍按 BM25 可检索范围生成候选，后者不贡献搜索候选

### Requirement: 搜索分类候选必须按空间分层分页

`POST /api/search/categories` SHALL 接受必需正整数 spaceId、可选 parentId、limit、cursor；parentId 省略或 null 表示根层，limit 默认 20、最大 100。返回 R 包装的 items、hasMore、nextCursor、treeVersion；条目仅包含 id、parentId、name、path、sortOrder。只展示可检索文档所用分类及必要祖先，同层按 sortOrder、id 升序。不存在或无候选的上下文统一返回空页，不披露隐藏分支或数量。

#### Scenario: 仅一个后代分支有可检索文档
- **WHEN** 用户只可检索“制度/报销”中的文档
- **THEN** 可以分层选择“制度/报销”路径，隐藏无可检索内容的兄弟分支

#### Scenario: 空分类与未分类文档
- **WHEN** 所选空间只有未分类文档，或指定空间及父分类不构成当前有效候选上下文
- **THEN** 返回 items=[]、hasMore=false、nextCursor=null、treeVersion=0，不回显隐藏目录版本

### Requirement: 搜索标签候选必须保持全局和停用关联语义

`POST /api/search/tags` SHALL 接受可选 nameQuery、limit、cursor，返回 R 包装的 items、hasMore、nextCursor，条目仅为 id、name、enabled。候选覆盖本人全部可检索已发布文档使用的标签，包含仍有关联的停用项，不随已选空间、分类、正文关键词、类型或时间动态收窄。nameQuery 去首尾空白后最多 64 个合法 Unicode code point，空白不限，按不区分大小写的字面包含匹配；按 tagId 升序分页，limit 默认 20、最大 100。

#### Scenario: 切换搜索空间
- **WHEN** 用户从空间 A 改选 B，且本人可检索文档中 A、B 使用不同标签
- **THEN** 标签目录仍是全局候选，已选标签按稳定 ID 保留；搜索结果由最终空间与标签交集决定

#### Scenario: 按名称查找停用标签
- **WHEN** 用户查询的名称含百分号或下划线，命中一个仍有关联的停用标签
- **THEN** 字符按字面值匹配，候选保留该标签并返回 enabled=false

### Requirement: 候选续页必须绑定用途并重新授权

候选游标 SHALL 绑定当前用户、搜索候选用途、资源或父节点、名称条件及排序位置，分类另绑定 treeVersion。cursor 必须是有界不透明值，最长 4096 个字符；跨用途、用户、资源或条件使用为 400，当前仍可访问的分类上下文发生树版本变化为 409。每页重新核对当前权限和发布事实；权限丧失后不得凭游标取得旧候选，无候选的分类上下文返回统一空页而非透露其树变更。

#### Scenario: 混用文档中心或其他用户游标
- **WHEN** 将文档中心候选游标、另一用户游标或其他名称条件的游标用于搜索候选
- **THEN** 返回 400，不继续沿用旧用途或身份读取

#### Scenario: 分类排序变化
- **WHEN** 两次分页间所选仍可访问的分类树被改名、移动或重排
- **THEN** 续页返回 409，客户端重新读取该目录，不拼接不同树版本页面

#### Scenario: 候选文档被撤权或归档
- **WHEN** 续页前原先贡献候选的文档失去当前检索资格
- **THEN** 后续结果排除这些文档贡献的独有候选，不回显失去资格原因或隐藏数量

### Requirement: 候选查询必须有界且区分空集合与失败

搜索候选端点 MUST 执行既有认证、主体启用和强制改密门禁，拒绝未知或重复输入、尾随 JSON、非法 ID、limit、cursor 及 URL 查询参数；正文上限 16 KiB，实际超限为 413，其他非法输入为 400。候选请求 SHALL 共享搜索实例与用户准入、总时间预算及响应上限，但不调用 Embedding、rerank 或关键词召回。不可可靠读取时返回安全 503，未知内部错误保持 500，不将故障伪装为空目录。

#### Scenario: 候选请求超限或数据库失败
- **WHEN** 无长度头的候选正文超过 16 KiB，或合法候选读取因依赖故障无法完成
- **THEN** 分别返回 413 或安全 503，不返回成功空页，不加载全部无界正文

#### Scenario: 搜索与候选共享在途容量
- **WHEN** 同一用户的搜索和候选读取已占满实例内该用户并发名额
- **THEN** 新请求按既有规则返回 429 与 Retry-After，不额外创建绕过容量的候选工作

### Requirement: 成功结果必须声明已应用筛选协议

实现组合筛选的后端 SHALL 在每个 `POST /api/search` 成功响应附带 `X-Search-Filter-Version: 1`，覆盖空结果、无筛选及合法降级。该头由实际执行服务生成，代理不得固定补写。正文响应结构不变。客户端提交任何有效限制条件时 MUST 在接受结果前确认该头精确为 1；缺失、冲突或未知版本视为筛选支持无法确认，不展示该次结果、不去掉条件重试。合法无筛选客户端不强制读取该头。

#### Scenario: 带条件请求落到旧实例
- **WHEN** 旧后端忽略筛选字段并返回合法成功数组，但没有版本头
- **THEN** 新页面丢弃该次结果并提示无法确认筛选支持，不展示为满足条件的结果

#### Scenario: 带条件的降级或空结果
- **WHEN** 新后端按全部条件完成 BM25 降级，或成功得到空集合
- **THEN** 响应仍带版本头，客户端可以正常区分结果和合法无命中

### Requirement: 增强搜索必须显式扩展输入并兼容原搜索

`POST /api/search/assisted` SHALL 接受既有 query、candidates、topK 及全部组合筛选，另接受 mode、selectionContext、selections。mode 仅为 ASSISTED 或 ORIGINAL，省略为 ASSISTED，显式 null 非法；上下文省略或 null 表示无，selections 省略为空数组但显式 null 非法。既有字段的类型、默认值、交叉校验和权限语义保持一致。`POST /api/search` 继续返回 R 包装数组并拒绝这些新增字段，不根据客户端类型或请求来源偷偷切换行为。

#### Scenario: 新调用仅有合法 query
- **WHEN** 用户向增强入口只提交合法 query
- **THEN** 使用 ASSISTED、candidates=50、topK=50、空筛选和空选择

#### Scenario: 原调用提交增强字段
- **WHEN** 客户端向原 `/api/search` 提交 mode 或 selections
- **THEN** 按未知字段返回 400，不忽略字段并假称增强已生效

#### Scenario: 原 AI 和采集调用
- **WHEN** AI 或检索采集工具使用原接口及原有合法数量和筛选
- **THEN** 保持有序分块数组及固定版本引用，不要求新增模式或词典上下文

### Requirement: 建议选择必须严格解码并验证上下文

selections SHALL 为至多 8 项的数组，每项只含 kind、start、end、termId；kind 仅为 CORRECTION 或 DISAMBIGUATION，位置为原 query 的精确整数 code point 半开区间，termId 为正整数且不超过 Long.MAX_VALUE。区间须合法、不重复且不重叠。非空选择要求非空有效 selectionContext；空选择不得携带上下文。ORIGINAL 不接受选择。未知或重复字段、溢出、小数、非法模式、种类及任一绑定不匹配为 400，已验证上下文的修订变化或到期为 409。

#### Scenario: 选择原文之外的位置
- **WHEN** end 超出 query 的 code point 长度，或两个选择区间重叠
- **THEN** 返回 400，不执行召回或部分采用

#### Scenario: 选择身份精度
- **WHEN** 合法 termId 超出 JavaScript 安全整数范围
- **THEN** 按精确 JSON 整数解码并比较，不经浮点舍入或字符串强制转换

#### Scenario: 修改条件复用建议
- **WHEN** 有效上下文绑定 PDF 与标签 A，但实际采用请求提交 Word 或标签 B
- **THEN** 返回 400，不把旧建议当作不同查询条件的已确认选择

### Requirement: 增强结果必须携带可验证的响应形状

增强入口成功 SHALL 返回 R 包装的对象，含有序 hits 数组和 assistance；不提供 total 或分页。assistance 须符合 search-query-assistance 的模式和字段契约；版本及身份使用精确十进制字符串，原文位置为有界整数。所有成功响应附 `X-Search-Assistance-Version: 1` 与 `X-Search-Filter-Version: 1`，由实际执行服务生成。客户端必须核对两个头及对象结构，缺失、冲突、未知版本或旧数组不得解释为增强成功。

#### Scenario: 原词模式或空命中
- **WHEN** 增强入口以 ORIGINAL 返回结果，或 ASSISTED 返回 hits=[]
- **THEN** 均返回完整对象及两个版本头，空 hits 与 suggestions 各自表达事实

#### Scenario: 请求落到旧服务
- **WHEN** 旧实例返回数组、404 或没有合法增强版本头
- **THEN** 客户端不能将其显示为已应用术语的结果，不自动向其他路径重发

#### Scenario: 有效表达被损坏
- **WHEN** 响应 effectiveQuery、原文位置、mode 或对应必需字段不满足契约
- **THEN** 客户端丢弃该次整体结果并提示协议不可确认，不只隐藏异常说明而展示无法核对的命中

### Requirement: 增强搜索必须在每路截取前保留完整条件

同义扩展、纠错和歧义采用、ORIGINAL 及合法降级 SHALL 继续在每路候选截取前执行相同 ACL、密级、归档、发布版本及全部组合筛选。词条公开范围不扩大文档可见集合，候选按固定分块身份去重。空间、分类、标签、类型或时间交集无命中须返回真实空 hits，不删除条件再次召回；分类、标签目录仍按现有可检索文档事实生成，不混入术语词典。

#### Scenario: 扩展词仅命中无权文档
- **WHEN** 扩展的正式名称存在于无权文档，而当前授权范围无符合结果
- **THEN** 可以显示公开词典关系，hits 为空，不返回隐藏身份、标题、数量或提高权限后的结果

#### Scenario: 文档例外与扩展
- **WHEN** 用户仅通过文档 view 例外可检索某篇已发布资料，搜索未限定空间且术语扩展命中它
- **THEN** 该文档仍可参与召回，不能用空间下拉候选作为额外白名单过滤它

#### Scenario: 采用建议后降级
- **WHEN** 带多标签和时间条件的纠错搜索发生 Embedding 或 rerank 降级
- **THEN** 返回的全部分块仍满足原完整条件，显示的采用关系与该次降级执行一致

#### Scenario: 公开术语没有可见分类
- **WHEN** 词典包含某公开术语但用户没有使用该名称的可检索分类或标签
- **THEN** 不把词条注入分类或标签候选，不借词典显示隐藏目录

### Requirement: 专题检索范围必须在所有召回分支中先于候选截取生效

专题检索 SHALL 支持跨空间的空间集合约束，或跨空间的显式文档集合约束，并在 BM25、向量候选截取及融合排序前与调用者当前 ACL、密级、空间归档和发布版本条件共同应用。范围约束只能缩小结果，不得替代用户授权；当前无可见匹配时返回合法空结果，不扩大检索范围。

#### Scenario: 多空间专题检索
- **WHEN** 专题选择多个空间，且各空间内有符合问题的当前可读发布资料
- **THEN** 召回只包含所选空间中的授权资料，其他空间的高排名材料不占用候选截取数量

#### Scenario: 跨空间显式文档集合检索
- **WHEN** 专题固定选择来自多个空间的若干文档
- **THEN** 召回仅包含这些文档中调用者当前可读的当前发布版本，不因其空间还有其他文档而扩大集合

#### Scenario: 范围中的文档被撤权或归档
- **WHEN** 专题范围内的文档失去当前检索资格、所在空间归档或不再具有可检索发布版本
- **THEN** 该文档不产生召回材料，其他结果仍须满足原范围和授权条件

#### Scenario: 范围内无可见匹配
- **WHEN** 范围内没有调用者当前可读且匹配查询的发布材料
- **THEN** 返回合法空结果或既有检索错误，不移除范围条件重试
