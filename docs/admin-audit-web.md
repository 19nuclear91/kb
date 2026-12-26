# 审计查询管理页面

入口为 `/admin/audits`，沿用用户端登录、强制改密与退出流程。当前账号必须具有精确的 `audit:read`；旧 `identity:audit:read`、角色名或写权限不代替该资格。空间目录读取失败不影响已确认的审计读取资格。

页面展示已记录的管理、本地登录和企业 SSO 登录／绑定事件。AI 调用审计和独立向量重建记录不在本页范围内；未查到事件不表示操作没有发生。

适用期与复审成功写入也进入既有审计：`DOCUMENT_APPLICABILITY_UPDATE`（目标 `document-version`）、`DOCUMENT_STEWARDSHIP_UPDATE`（目标 `document`，操作 assign/reassign/unassign/cycle）和 `DOCUMENT_STEWARDSHIP_CONFIRM`（目标 `document`）。仍只需当前 `audit:read`，不要求目标文档阅读或空间管理资格；匹配重试不重复写成功事件。摘要只展示批准的日期、责任人 ID、周期、版本及是否提供原因，不显示原因正文、显示名或文档标题。契约见[审计主规格](../openspec/specs/audit-query/spec.md)，发布及离线未验证边界见[知识适用期与复审](knowledge-validity-review.md)。

授权管理审计覆盖空间 ACL、文档例外及管理角色绑定的创建/期限修改，并以 `AUTHORIZATION_REVIEW_DECISION` 记录确认、周期变更或撤销。全局详情只投影稳定授权 ID、权限位、期限、复核日、修订和固定状态，不显示标题、正文、姓名、原因或主体显示名；查询仅需当前 `audit:read`，不依赖目标资源仍存在。

## 筛选与时间

常用条件为时间、结果和操作域，高级条件为操作、操作者 ID、目标类型与 ID、请求标识和本地登录用户名。条件按 AND 精确匹配，保留大小写和特殊字符，空字段省略。非空文本含首尾空白、控制字符或超长时提示错误，不静默修剪。

操作域和操作最多 128 个 Unicode 字符，目标类型 64，请求标识 256，用户名 128。ID 须为正整数且不超过 Long.MAX_VALUE；填写目标 ID 时须同时填写目标类型。未知但合法的操作域或类型仍可查询。本地登录用户名只匹配本地登录事件，与 SSO 操作域组合通常为空结果。

默认时间为服务端确定的最近 7 天。自定义时间按设备本地时区输入，必须同时填写两端，起点早于终点，跨度最多 31 天；起点包含、终点不包含。页面显示服务端实际窗口，时间显示格式不改变请求中的微秒精度。

## 继续读取与恢复

每次读取 20、50 或 100 条，按服务端顺序继续追加。页面显示已加载数量和本次实际时间范围，不提供总数或跳页。新事件不会改变已经确定的续页窗口；需要读取最近事件时使用刷新。

编辑筛选草稿不会自动查询，也不影响现有列表的继续读取。提交合法筛选、改变每次条数或刷新会关闭详情并重新开始；刷新使用已提交条件，默认范围重新定界，自定义范围保留。重置恢复最近 7 天和每次 20 条。

续页暂时失败保留已确认部分，手动重试沿用失败页游标，成功后只追加一次。参数或游标失效时重新查询。列表或详情收到 403 时立即清理整页资料和筛选，再有界核对当前权限；清理不等待身份核对或错误响应体取消。即便核对结果仍显示有资格，也不会自动循环读取，需要显式重试。空间目录的加载、清空、恢复或故障不解除拒绝，也不重置正常查询及筛选草稿；真正的权限事实或身份代次变化可重新确认后恢复。401 沿用既有登录恢复。

## 事件详情与资料隔离

点击事件打开详情抽屉，按该事件 UUID 读取元数据及字段前后变化。摘要不可用时保留元数据并明确提示；摘要可用但变化为空时显示“无可展示变更”。详情 404 只清理该详情，不把整页列表解释为空。切换事件、关闭抽屉或刷新时，旧响应不能恢复旧内容。

事件和主体 ID、版本及计数完整显示，超过 JavaScript 安全整数范围也不舍入。`false`、`0`、空字符串和 `null` 分别展示，未记录的操作者或目标保持“未记录”，不猜测为系统用户。未知代码与 HTML 标记都按文本展示。页面不联查账号、角色、空间或文档名称。

筛选、列表、时间窗口、游标和详情仅保留在当前页面内存，不写入页面地址、浏览器存储或遥测。进入后台、退出、强制改密、切换身份或失去资格后清理资料；恢复时先确认身份和权限，再使用最近 7 天默认条件重新读取。

## 部署与回退

使用现有 `kb-web` 静态托管和 SPA 回退。登录后的安全返回路径只接受精确 `/admin/audits`，不携带筛选。页面使用已有后端 GET API，不需要新增数据库迁移或权限 code；需要的角色通过既有管理流程获得 `audit:read`，前端不自动授权。

回退时恢复前一版静态产物；审计数据和原权限绑定保持原状。认证与审计 API 继续使用 no-store；代理日志沿用现有敏感参数保护约定。

## 验证边界

仅执行明确文件白名单的进程内单元测试、TypeScript 类型检查与 Vite 静态构建。API 传输、会话和权限均使用替身；页面单元测试替换查询组合式函数，权限组件独立挂载。

未执行集成或端到端测试，未启动应用、浏览器、HTTP 测试服务器、数据库、Redis、MinIO、Docker、模型或供应商服务。未编写或执行 README、说明文档、注释、规格或示例的内容断言测试。这些检查不能证明真实服务、浏览器、部署效果或审计生产者的完整性。

## 当前前端回归

Vue 版本在 `kb-web` 目录执行：

```powershell
npm test -- --run src/admin/auditApi.test.ts src/admin/auditQuery.test.ts src/admin/audits.test.ts src/admin/audit-access.test.ts src/navigation.test.ts src/session.test.ts src/api.test.ts
npm run typecheck
npm run build
```

## 本次执行记录

2026-10-24，Windows PowerShell，Node.js 24.21.0、npm 11.19.0。在 `kb-web` 目录执行：

```powershell
npm test -- --run src/admin/auditApi.test.ts src/admin/auditQuery.test.tsx src/admin/audits.test.tsx src/admin/audit-access.test.tsx src/navigation.test.tsx src/session.test.ts src/api.test.ts
npm run typecheck
npm run build
```

修复两项 403 边界问题后，最终白名单测试为 7 个文件、141 项通过，0 失败。新增回归覆盖慢身份／资格核对、错误体取消等待、取消与身份代次隔离，以及权限先返回、空间目录后返回或故障时的拒绝保持和正常查询保留。前期定向执行结果与最终结果存在重叠，不累计为独立用例数。TypeScript 类型检查通过；Vite 静态构建成功。测试使用 jsdom 与替身，没有运行完整应用或真实浏览器。

版本变更说明成功写入使用 DOCUMENT_CHANGE_NOTE_UPDATE，目标类型 document-version。投影字段仅为 documentId、versionId、baseVersionId、hasNote、noteVersion、visibleToReaders、reasonProvided 的前后值；说明正文、原因和标题不进入审计投影。匹配重放不重复记成功事件，读取和对比不写审计。

## 企业术语维护审计

新增 `SEARCH_TERM_CREATE`／`SEARCH_TERM_UPDATE`（目标 `search-term`）和 `SEARCH_CORRECTION_CREATE`／`SEARCH_CORRECTION_UPDATE`（目标 `search-correction`），独立启停归入对应 UPDATE。首次成功维护与词条、词典修订和命令回执由同一事务承载一条事件，匹配重放不重复追加。管理 HTTP 和前端已知域筛选／固定摘要展示已接入；仅完成离线核对，不表示真实环境验收。

术语摘要仅投影 termId、enabled、version、dictionaryRevision 和 changedFields；纠错另投影 correctionId 及前后 targetTermId。changedFields 按实体分别限制为 canonicalName／description／aliases／enabled，或 wrongExpression／targetTermId／enabled。这些仅是字段名称，不携带标准名称、释义、别名或错误表达正文，也不回显查询、selectionContext、输入摘要或原始回执。已知字段损坏时保留事件元数据并标记摘要不可用，不补查当前词典或文档。

仍要求当前精确 `audit:read`，词典 read／write 不代替审计资格。停用或目标当前不可用不会删除存储的历史事件。现有未知但合法操作域／目标类型查询保持兼容，白名单仅约束摘要投影，不新增查询拒绝规则。普通搜索、建议采用、管理读取和被拒维护不产生成功词典维护审计。

词典变更已于 2026-11-24 同步主规格并归档。本次证据仅为独立审计生产／投影／查询测试、事务调用替身和编译后依赖检查；真实数据库审计提交、锁与回滚未验证。执行记录见[归档验证记录](../openspec/changes/archive/2026-11-24-search-correction-and-enterprise-terminology/verification.md)；搜索混合表达的 W4 历史警告保留在[核验报告](../openspec/changes/archive/2026-11-24-search-correction-and-enterprise-terminology/verify-report.md)，后续[修复记录](search-terminology-w4-fix.md)单独说明前端定向验证。
