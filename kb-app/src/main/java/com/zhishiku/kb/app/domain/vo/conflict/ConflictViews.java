package com.zhishiku.kb.app.domain.vo.conflict;

import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandType;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.enums.conflict.ConflictFreshness;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.enums.conflict.ConflictResultReason;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictEvidenceField;
import com.zhishiku.kb.common.enums.conflict.ConflictFindingType;
import com.zhishiku.kb.common.enums.conflict.ConflictReviewDecision;
import com.zhishiku.kb.common.enums.conflict.ConflictSettlementStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 冲突检查公开 API 的固定响应结构。 */
public final class ConflictViews {
    private ConflictViews() {
    }

    @Schema(description = "可发起检查的当前已发布文档候选页")
    public record CandidatePage(
            @Schema(description = "当前权限过滤后的文档候选")
            List<Candidate> items,
            @Schema(description = "是否存在下一页")
            boolean hasMore,
            @Schema(description = "下一页不透明游标；无下一页时为空", nullable = true)
            String nextCursor
    ) {
    }

    @Schema(description = "当前授权下可选择的一份固定发布来源")
    public record Candidate(
            @Schema(description = "文档正整数 ID，规范十进制字符串")
            String documentId,
            @Schema(description = "当前授权文档标题")
            String title,
            @Schema(description = "当前文档所属空间名称")
            String spaceName,
            @Schema(description = "当前已发布版本正整数 ID，规范十进制字符串")
            String versionId,
            @Schema(description = "文档内当前发布版本号，从1开始")
            int versionNo,
            @Schema(description = "适用期声明修订号，非负十进制字符串；0表示该版本没有适用期声明行")
            String applicabilityRevision,
            @Schema(description = "截止日期类型：UNDECLARED未声明、OPEN_ENDED长期有效、DATE明确截止日期；生效日独立返回")
            ConflictApplicabilityKind applicabilityKind,
            @Schema(description = "适用期生效日期YYYY-MM-DD；未声明时为空", nullable = true)
            LocalDate effectiveFrom,
            @Schema(description = "适用期截止日期YYYY-MM-DD；未声明或长期有效时为空", nullable = true)
            LocalDate effectiveUntil
    ) {
        @Override
        public String toString() {
            return "ConflictCandidate[documentId=" + documentId + "]";
        }
    }

    @Schema(description = "本人当前可读检查历史分页")
    public record CheckPage(
            @Schema(description = "当前权限过滤后的本人检查")
            List<CheckSummary> items,
            @Schema(description = "是否存在下一页")
            boolean hasMore,
            @Schema(description = "下一页不透明游标；无下一页时为空", nullable = true)
            String nextCursor
    ) {
    }

    @Schema(description = "一次个人检查的生命周期和当前可见范围摘要")
    public record CheckSummary(
            @Schema(description = "检查正整数 ID，规范十进制字符串")
            String checkId,
            @Schema(description = "固定主文档的当前授权摘要")
            SourceSummary main,
            @Schema(description = "检查整体执行状态：PENDING、RUNNING、COMPLETED、INCOMPLETE或CANCELLED")
            ConflictCheckState state,
            @Schema(description = "服务端受理时间，带时区")
            OffsetDateTime createdAt,
            @Schema(description = "所有比较对终结或取消胜出的时间，未终结时为空", nullable = true)
            OffsetDateTime finishedAt,
            @Schema(description = "个人内容自动清理时间，整体执行终结后180天")
            OffsetDateTime contentExpiresAt,
            @Schema(description = "仅统计当前可显示比较对的数量，不包括隐藏来源")
            PairCounts visiblePairs
    ) {
    }

    @Schema(description = "固定来源的当前授权展示摘要")
    public record SourceSummary(
            @Schema(description = "文档正整数 ID，规范十进制字符串")
            String documentId,
            @Schema(description = "当前授权文档标题")
            String title,
            @Schema(description = "当前文档所属空间名称")
            String spaceName,
            @Schema(description = "固定版本正整数 ID，规范十进制字符串")
            String versionId,
            @Schema(description = "文档内固定版本号")
            Integer versionNo,
            @Schema(description = "适用期声明修订号；0表示该版本没有适用期声明行")
            String applicabilityRevision,
            @Schema(description = "截止日期类型：UNDECLARED未声明、OPEN_ENDED长期有效、DATE明确截止日期")
            ConflictApplicabilityKind applicabilityKind,
            @Schema(description = "适用期生效日期YYYY-MM-DD；未知时为空", nullable = true)
            LocalDate effectiveFrom,
            @Schema(description = "适用期截止日期YYYY-MM-DD；未声明或长期有效时为空", nullable = true)
            LocalDate effectiveUntil
    ) {
        @Override
        public String toString() {
            return "ConflictSourceSummary[documentId=" + documentId + ", versionId=" + versionId + "]";
        }
    }

    @Schema(description = "当前可见比较对的执行数量汇总")
    public record PairCounts(
            @Schema(description = "当前可见比较对总数")
            int total,
            @Schema(description = "待执行数")
            int pending,
            @Schema(description = "执行中数")
            int running,
            @Schema(description = "正常完成数")
            int completed,
            @Schema(description = "无法检查数")
            int unavailable,
            @Schema(description = "失败数")
            int failed,
            @Schema(description = "取消数")
            int cancelled
    ) {
    }

    @Schema(description = "本人检查完整详情；仅包含当前授权且证据可核验的比较对")
    public record CheckDetail(
            @Schema(description = "检查整体生命周期摘要")
            CheckSummary summary,
            @Schema(description = "逐对当前授权投影后的比较结果")
            List<PairDetail> pairs
    ) {
    }

    @Schema(description = "一份主文档与一份参考文档的独立执行及结算结果")
    public record PairDetail(
            @Schema(description = "比较对正整数 ID，规范十进制字符串")
            String pairId,
            @Schema(description = "固定参考文档的当前授权摘要")
            SourceSummary reference,
            @Schema(description = "比较对执行状态")
            ConflictPairState state,
            @Schema(description = "当前来源新鲜度：CURRENT、NEEDS_RECHECK或UNVERIFIABLE")
            ConflictFreshness freshness,
            @Schema(description = "固定安全失败原因；正常完成时为空", nullable = true)
            ConflictResultReason failureCode,
            @Schema(description = "独立模型用量与额度结算事实")
            UsageDetail usage,
            @Schema(description = "完成且证据可核验的疑点列表")
            List<FindingDetail> findings,
            @Schema(description = "当前是否具备本人复核资格；同时要求主文档edit、来源CURRENT、证据可核验及比较对完成")
            boolean canReview
    ) {
    }

    @Schema(description = "单对模型用量和额度结算状态")
    public record UsageDetail(
            @Schema(description = "NOT_INVOKED未调用、KNOWN真实统计可靠、UNKNOWN实际用量无法确认")
            ConflictUsageStatus usageStatus,
            @Schema(description = "可靠统计的输入 token 数；UNKNOWN 时为空", nullable = true)
            Long promptTokens,
            @Schema(description = "可靠统计的输出 token 数；UNKNOWN 时为空", nullable = true)
            Long completionTokens,
            @Schema(description = "可靠统计的总 token 数；UNKNOWN 时为空", nullable = true)
            Long totalTokens,
            @Schema(description = "NOT_REQUIRED、RESERVED、PENDING、SETTLED或REVIEW")
            ConflictSettlementStatus settlementStatus
    ) {
    }

    @Schema(description = "经证据位置校验的个人疑点")
    public record FindingDetail(
            @Schema(description = "疑点正整数 ID，规范十进制字符串")
            String findingId,
            @Schema(description = "金额、比例、数量、日期或办理期限")
            ConflictFindingType type,
            @Schema(description = "双方规定共同涉及的事项")
            String subject,
            @Schema(description = "主文档原始规定及数值口径")
            String mainStatement,
            @Schema(description = "参考文档原始规定及数值口径")
            String referenceStatement,
            @Schema(description = "主文档中可确定的数值原文；不确定时为空", nullable = true)
            String mainRawValue,
            @Schema(description = "参考文档中可确定的数值原文；不确定时为空", nullable = true)
            String referenceRawValue,
            @Schema(description = "主文档数值单位原文；无法确定时为空", nullable = true)
            String mainUnit,
            @Schema(description = "参考文档数值单位原文；无法确定时为空", nullable = true)
            String referenceUnit,
            @Schema(description = "主文档约束方向原文，如不超过或至少", nullable = true)
            String mainComparator,
            @Schema(description = "参考文档约束方向原文", nullable = true)
            String referenceComparator,
            @Schema(description = "双方适用条件及其对应关系")
            List<String> conditions,
            @Schema(description = "待人工判断的疑点理由，不代表已证实冲突")
            String reason,
            @Schema(description = "仍需人工核实的条件、单位或日期信息")
            List<String> needsReview,
            @Schema(description = "双方来自固定来源的逐字证据")
            List<EvidenceDetail> evidence,
            @Schema(description = "该疑点的本人追加复核历史")
            List<ReviewDetail> reviews
    ) {
        @Override
        public String toString() {
            return "ConflictFindingDetail[findingId=" + findingId + ", type=" + type + "]";
        }
    }

    @Schema(description = "绑定固定来源结构块或表格单元格的逐字证据")
    public record EvidenceDetail(
            @Schema(description = "证据侧：MAIN主文档或REFERENCE参考文档")
            ConflictSourceRole side,
            @Schema(description = "来源块顺序索引")
            int blockIndex,
            @Schema(description = "BODY正文或TABLE_CELL表格单元格")
            ConflictEvidenceField field,
            @Schema(description = "表格行号；正文证据时为空", nullable = true)
            Integer row,
            @Schema(description = "表格列号；正文证据时为空", nullable = true)
            Integer column,
            @Schema(description = "证据起始Unicode code point索引，包含该位置")
            int startCodePoint,
            @Schema(description = "证据结束Unicode code point索引，不包含该位置")
            int endCodePoint,
            @Schema(description = "与固定来源指定区间逐字相同的引文")
            String quote,
            @Schema(description = "可信结构快照中的标题路径；无标题时为空", nullable = true)
            String heading,
            @Schema(description = "可信原件页码；未知时为空，不由模型推断", nullable = true)
            Integer page
    ) {
        @Override
        public String toString() {
            return "ConflictEvidenceDetail[side=" + side + ", blockIndex=" + blockIndex + "]";
        }
    }

    @Schema(description = "本人对疑点的一次不可变复核修订")
    public record ReviewDetail(
            @Schema(description = "单疑点内单调递增的复核修订号，正十进制字符串")
            String revision,
            @Schema(description = "CONFLICT确认冲突、REASONABLE_DIFFERENCE合理差异、NEEDS_REVIEW待核实")
            ConflictReviewDecision decision,
            @Schema(description = "本人填写的复核原因")
            String reason,
            @Schema(description = "复核提交时间，带时区")
            OffsetDateTime createdAt
    ) {
        @Override
        public String toString() {
            return "ConflictReviewDetail[revision=" + revision + ", decision=" + decision + "]";
        }
    }

    @Schema(description = "已完成的命令最小回执，不授予读取检查内容的资格")
    public record CommandReceipt(
            @Schema(description = "原命令请求 UUID")
            UUID requestId,
            @Schema(description = "CREATE、CANCEL、DELETE_CONTENT或SAVE_REVIEW")
            ConflictCommandType operation,
            @Schema(description = "ACCEPTED已受理、COMPLETED已完成、CONTENT_ERASED内容已清理或REJECTED已拒绝")
            ConflictCommandState state,
            @Schema(description = "固定操作错误码；成功时为空", nullable = true)
            ConflictErrorCode resultCode,
            @Schema(description = "已完成命令的受理/完成时间；ACCEPTED时为空", nullable = true)
            OffsetDateTime completedAt
    ) {
    }

    @Schema(description = "创建检查受理后的最小回执，不代表任何比较对已经完成")
    public record Accepted(
            @Schema(description = "检查正整数 ID，规范十进制字符串")
            String checkId,
            @Schema(description = "检查当前整体状态")
            ConflictCheckState state,
            @Schema(description = "服务端受理时间，带时区")
            OffsetDateTime acceptedAt
    ) {
        @Override
        public String toString() {
            return "ConflictAccepted[checkId=" + checkId + ", state=" + state + "]";
        }
    }

    @Schema(description = "取消操作的最小执行回执；不返回来源、疑点或隐藏数量")
    public record ExecutionReceipt(
            @Schema(description = "本人提交的原取消请求UUID")
            UUID requestId,
            @Schema(description = "检查正整数ID，规范十进制字符串")
            String checkId,
            @Schema(description = "已终结的执行状态：CANCELLED取消胜出、COMPLETED完成先胜出、INCOMPLETE检查已部分完成")
            ConflictCheckState state,
            @Schema(description = "原执行终结时间，带时区ISO-8601")
            OffsetDateTime finishedAt
    ) {
    }

    @Schema(description = "冲突检查接口固定失败代码")
    public record Error(
            @Schema(description = "固定业务错误目录中的错误码")
            ConflictErrorCode errorCode
    ) {
    }
}
