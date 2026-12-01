# knowledge-conflict-checks 二次 verify

本次按用户要求执行“核验 → 修复 CRITICAL/WARNING → 重新核验”循环，验收仍限于约定的离线范围。

## 第1轮

任务39/39，规划工件齐备。重新核对45个需求、141个场景的实现和测试，重点检查个人内容清理、迟到结果、用量独立性、身份和前端恢复。

- CRITICAL：0。
- WARNING W1：`ConflictCheckRunnerImpl.finish` 在检查/比较对被个人内容清理删除后直接返回，导致仍存在的独立usage无法收到迟到可靠统计。取消后按未知结算、用户提前删除与迟到回包的顺序即可触发。应依据原usageId与executionDigest核对独立账本，只补用量、不恢复正文。
- WARNING W2：`ConflictCheckRunnerImpl.process` 对输出整体校验失败统一改为UNKNOWN。例如app的findingLimit小于AI返回条目数时，已知可靠prompt/completion被丢弃。应独立验证可靠用量，在拒绝疑点结果时仍保留统计。

新增进程内回归用例在修复前复现W1/W2，随后实施修复。未执行迁移、服务或外部依赖测试。

## 第2轮

W1/W2修复后的定向后端白名单34项通过。独立账本只接受原usageId、匹配executionDigest且已终结的记录；不恢复正文或重发。结果失败仍保留合法可靠用量。

- CRITICAL：0。
- WARNING W3：`ConflictCreate`创建收到403/404后只清空已选集合，`SourcePicker`仍保留旧候选标题及在途分页。撤权后的旧标题可能继续显示，迟到分页还可恢复它。应在失败时失效候选作用域并重新核验，旧响应不能写入新作用域。

## 第3轮

W3的失败用例已复现，修复后前端白名单43项、类型检查、构建和包体隔离通过。

- CRITICAL：0。
- WARNING W4：`ConflictModelOutput.validateEvidence`只核验数值文字，没有核验所报单位/比较方向属于同侧原文。模型可把“元”写成“万元”或凭空填写“至少”，仍进入确定性归一。应核验非空单位和比较方向来自本侧已验证引文；有真实证据但目录不支持的表达仍保持待核实。

## 第4轮：最终复验

W4新增用例在修复前失败，修复后AI白名单46项通过。重新核对规划、实现、已有场景映射和四项修复的相邻路径，未发现新的CRITICAL或WARNING，按用户规则停止循环。

| 维度 | 结果 |
|---|---|
| 完整性 | CLI确认39/39任务，未完成项为空，跟踪文件均可读；45个ADDED需求均有实现，无MODIFIED/REMOVED/RENAMED |
| 正确性 | 结合[原需求/场景映射](verification-report.md)核对141个场景；W1～W4均已修复，失败复现及修复后回归完成 |
| 一致性 | 本人资格、固定版本/日期、完整材料、逐对一次调用、独立用量、永久墓碑、默认关闭、分层与私有页面隔离保持设计约束 |
| CRITICAL | **0** |
| WARNING | **0** |
| SUGGESTION | **0** |

### 修复证据

| 问题 | 最终实现 | 回归 |
|---|---|---|
| W1 个人内容清理后迟到用量丢失 | `kb-app/src/main/java/com/zhishiku/kb/app/service/impl/conflict/ConflictCheckRunnerImpl.java:142`：检查与比较对已删除时锁定独立usage，只接受匹配原executionDigest且已终结的账本；仍沿用UNKNOWN条件更新，已知事实不被覆盖，已按未知结算后转REVIEW | `ConflictExecutionRaceTest`补充清理后回包，以及错误摘要/未终结记录拒绝；不写疑点、不重发 |
| W2 结果拒绝抹除可靠统计 | 同文件`:77`和`:270`：用量合法性单独校验，疑点数量等结果错误保留可靠统计；非法、负值、溢出或缺失统计仍UNKNOWN | `ConflictCheckRunnerImplTest.resultRejectedByConfiguredFindingLimitStillKeepsReliableUsage`验证输出拒绝、18020 token完整保留且无疑点写入 |
| W3 撤权后候选旧标题残留 | `kb-web/src/knowledgeConflicts/ConflictCreate.vue:50`：提交前固定ID载荷；失败后清空选择并更换候选组件代次，卸载旧请求；组件卸载后迟到提交不导航 | `pages.test.ts`补充404撤权与迟到分页，验证双方旧候选标题均消失且只有一次POST |
| W4 伪造单位或比较方向 | `kb-ai/src/main/java/com/zhishiku/kb/ai/model/ConflictModelOutput.java:179`：完整引用校验后，非空单位/比较方向必须逐字存在于同侧引文；指令同步要求原文或null | `ConflictModelOutputTest`拒绝伪造万元、至少及跨侧口径；有证据的美元仍NEEDS_REVIEW，真实表格口径保留 |

### 本轮执行结果

以下均为进程内显式离线白名单，未增加文档存在性/文本匹配测试。

```powershell
mvn -o -pl kb-app -am '-Dtest=ConflictCheckRunnerImplTest,ConflictExecutionRaceTest,ConflictContentServiceTest,ConflictSettlementServiceTest,KnowledgeConflictMapperTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
mvn -o -pl kb-ai -am '-Dtest=ConflictModelOutputTest,ConflictValueNormalizerTest,ConflictAnalysisModelTest,ConflictInferenceTest,OpenAiChatTransportTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

后端分别34项和46项通过。新增后端用例5项；含既有离线记录，去重覆盖295项。

在 `kb-web` 执行：

```powershell
npx vitest run src/knowledgeConflicts/api.test.ts src/knowledgeConflicts/pages.test.ts src/knowledgeConflicts/routes.test.ts src/routing/PageLoadBoundary.test.ts src/reviews/lifecycle.test.ts
npm run build
npm run bundle:report -- --check-isolation
```

前端43项通过；新增1项，含既有白名单去重覆盖181项。`build`包含vue-tsc类型检查，生产静态构建与显式包体隔离通过。

`openspec validate knowledge-conflict-checks --strict`、`git -c core.whitespace=cr-at-eol diff --check`通过。先前故意复现问题的失败运行不计入最终通过结果，不把各轮重复运行相加。

真实数据库迁移/锁/事务、Redis、网络退出时限、解析器、新上传文件链路、供应商与模型业务效果、浏览器联调和部署仍为约定的验证范围外，不从离线通过推断其已验证。本报告记录verify阶段；随后按用户要求完成主规格同步与归档，见[归档记录](archive-record.md)。
