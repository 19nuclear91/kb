package com.zhishiku.kb.app.domain.vo.answercard;

import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** 答案卡依据变化的授权查询响应；正文和审核意见由既有工作区独立读取。 */
public final class AnswerCardImpactViews {
    private AnswerCardImpactViews() {
    }

    @Schema(description = "当前授权范围内的标准答案影响分页")
    public record Page<T>(
            @Schema(description = "本页已授权的影响记录")
            List<T> items,
            @Schema(description = "当前授权结果是否有下一页")
            boolean hasMore,
            @Schema(description = "绑定用户、视图和筛选条件的续页游标")
            String nextCursor,
            @Schema(description = "本次查询使用的业务日期，YYYY-MM-DD")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            LocalDate asOfDate
    ) {
    }

    @Schema(description = "固定待办的来源变化或处理历史页")
    public record TaskPage<T>(
            @Schema(description = "该页所属的固定待办标识，精确十进制字符串")
            String taskId,
            @Schema(description = "当前可见的本页记录，按服务端固定顺序排列")
            List<T> items,
            @Schema(description = "当前授权范围是否还有下一页")
            boolean hasMore,
            @Schema(description = "绑定本人、待办及历史类型的续页游标，末页为空")
            String nextCursor,
            @Schema(description = "查询业务日期，YYYY-MM-DD")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            LocalDate asOfDate
    ) {
        public TaskPage(String taskId, Page<T> page) {
            this(taskId, page.items(), page.hasMore(), page.nextCursor(), page.asOfDate());
        }
    }

    @Schema(description = "来源版本在指定适用期修订时的日期声明")
    public record Declaration(
            @Schema(description = "生效日，YYYY-MM-DD，包含当天；空表示未声明")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            LocalDate effectiveFrom,
            @Schema(description = "截止类型：UNDECLARED未声明、OPEN_ENDED明确长期有效、DATE指定截止日")
            String untilKind,
            @Schema(description = "截止日，YYYY-MM-DD，包含当天；仅DATE有值")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            LocalDate effectiveUntil
    ) {
    }

    @Schema(description = "一份固定原依据及其核对目标")
    public record Source(
            @Schema(description = "来源文档标识，精确十进制字符串")
            String documentId,
            @Schema(description = "当前授权读取到的文档标题")
            String title,
            @Schema(description = "原卡片修订绑定的版本标识")
            String originalVersionId,
            @Schema(description = "原固定版本序号，精确十进制字符串")
            String originalVersionNo,
            @Schema(description = "最后一次核对目标版本标识")
            String targetVersionId,
            @Schema(description = "最后一次核对目标版本序号，精确十进制字符串")
            String targetVersionNo,
            @Schema(description = "原绑定的适用期修订号，精确十进制字符串")
            String originalApplicabilityVersion,
            @Schema(description = "目标版本的适用期修订号，精确十进制字符串")
            String targetApplicabilityVersion,
            @Schema(description = "已登记的初始化及日常变更次数，不含结案对照")
            int changeCount,
            @Schema(description = "首次影响发生时间，ISO8601带时区")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            OffsetDateTime firstImpactAt,
            @Schema(description = "最近影响发生时间，ISO8601带时区")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            OffsetDateTime lastImpactAt,
            @Schema(description = "是否由存量初始化发现")
            boolean initialized,
            @Schema(description = "已登记变化类型，取值 PUBLICATION、APPLICABILITY、INITIALIZATION")
            List<String> changeTypes,
            @Schema(description = "原发布修订保存的来源日期声明")
            Declaration originalDates,
            @Schema(description = "当前核对目标的声明，已结案时固定在批准时的适用期修订")
            Declaration targetDates
    ) {
    }

    @Schema(description = "本人标准答案复核清单项目")
    public record Item(
            @Schema(description = "固定复核待办标识")
            String taskId,
            @Schema(description = "答案卡标识")
            String cardId,
            @Schema(description = "卡片所属空间标识")
            String spaceId,
            @Schema(description = "原发布修订的问题文本")
            String question,
            @Schema(description = "PENDING待复核、EDITING修订中、IN_REVIEW审核中、BLOCKED受阻、COMPLETED已完成")
            String status,
            @Schema(description = "受影响的原发布修订标识")
            String originalRevisionId,
            @Schema(description = "来源变化次数，不含结案对照")
            int changeCount,
            @Schema(description = "首次影响时间，ISO8601带时区")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            OffsetDateTime firstImpactAt,
            @Schema(description = "最近影响时间，ISO8601带时区")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            OffsetDateTime lastImpactAt,
            @Schema(description = "是否由存量初始化建立")
            boolean initialized,
            @Schema(description = "命中所查文档版本的变更类型：PUBLICATION 换版、APPLICABILITY 日期更正、INITIALIZATION 初始化；本人清单为空数组")
            List<String> matchedChangeTypes,
            @Schema(description = "每个固定原依据及核对目标")
            List<Source> sources
    ) {
    }

    @Schema(description = "指定文档版本的影响清单及核对覆盖情况")
    public record DocumentPage(
            @Schema(description = "所选文档标识")
            String documentId,
            @Schema(description = "所选固定版本标识")
            String versionId,
            @Schema(description = "PENDING分析尚未完整、COMPLETE本次核对已完整")
            String coverage,
            @Schema(description = "当前授权可见项目按五种状态统计的精确十进制数量")
            StatusCounts statusCounts,
            @Schema(description = "本页授权影响项目")
            List<Item> items,
            @Schema(description = "是否有下一页")
            boolean hasMore,
            @Schema(description = "绑定目标、状态和授权人的下一页游标")
            String nextCursor,
            @Schema(description = "本次查询使用的业务日期，YYYY-MM-DD")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            LocalDate asOfDate
    ) {
    }

    @Schema(description = "影响待办的五类当前可见状态数量")
    public record StatusCounts(
            @Schema(description = "尚未按受影响依据修订")
            @JsonProperty("PENDING")
            String pending,
            @Schema(description = "已开始修订或待重审")
            @JsonProperty("EDITING")
            String editing,
            @Schema(description = "当前有受影响修订送审")
            @JsonProperty("IN_REVIEW")
            String inReview,
            @Schema(description = "当前存在全局处理阻碍")
            @JsonProperty("BLOCKED")
            String blocked,
            @Schema(description = "已由新审核轮次解决")
            @JsonProperty("COMPLETED")
            String completed
    ) {
    }

    @Schema(description = "固定影响待办及解决证据")
    public record Task(
            @Schema(description = "固定待办标识")
            String taskId,
            @Schema(description = "答案卡标识")
            String cardId,
            @Schema(description = "卡片所属空间标识")
            String spaceId,
            @Schema(description = "原发布修订的问题文本")
            String question,
            @Schema(description = "PENDING待复核、EDITING修订中、IN_REVIEW审核中、BLOCKED受阻、COMPLETED已完成")
            String status,
            @Schema(description = "受影响的原发布修订标识")
            String originalRevisionId,
            @Schema(description = "实际建单时间，ISO8601带时区")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            OffsetDateTime createdAt,
            @Schema(description = "是否由存量初始化建立")
            boolean initialized,
            @Schema(description = "当前阻碍类别，NEEDS_REASSIGN、ARCHIVED 或 NO_SOURCE")
            String blocker,
            @Schema(description = "结案时批准的新修订标识，活动待办为空")
            String completedRevisionId,
            @Schema(description = "结案审核轮次序号，活动待办为空")
            String completedRoundNo,
            @Schema(description = "结案时间，ISO8601带时区，活动待办为空")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            OffsetDateTime completedAt,
            @Schema(description = "当前可读的冻结审核轮次是否存在已换版或适用期修订已变化的依据，需重新核对后再送审")
            boolean reviewSourceChanged,
            @Schema(description = "当前责任人或结案时责任人的最小身份，未指定时为空")
            AnswerCardViews.Person responsible,
            @Schema(description = "解决修订当前展示状态：AVAILABLE可展示、HISTORICAL已被取代、SOURCE_CHANGED依据变化、NOT_YET_EFFECTIVE尚未生效、EXPIRED已届满；未结案为空")
            String completedAvailability,
            @Schema(description = "原修订全部固定依据的影响摘要")
            List<Source> sources
    ) {
    }

    @Schema(description = "固定来源变化历史")
    public record Change(
            @Schema(description = "来源变化记录标识")
            String changeId,
            @Schema(description = "来源文档标识")
            String documentId,
            @Schema(description = "PUBLICATION换版、APPLICABILITY日期更正或INITIALIZATION存量核对")
            String changeType,
            @Schema(description = "业务发生时间，ISO8601带时区")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            OffsetDateTime eventAt,
            @Schema(description = "系统登记时间，ISO8601带时区")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            OffsetDateTime recordedAt,
            @Schema(description = "事件前固定版本，日期更正时为空")
            String baseVersionId,
            @Schema(description = "事件后核对版本标识")
            String targetVersionId,
            @Schema(description = "事件前适用期修订号")
            String baseApplicabilityVersion,
            @Schema(description = "事件后适用期修订号")
            String targetApplicabilityVersion,
            @Schema(description = "是否为存量初始化核对")
            boolean initialized
    ) {
    }

    @Schema(description = "待办处理进度历史，不包含审核意见")
    public record History(
            @Schema(description = "历史记录标识")
            String historyId,
            @Schema(description = "CREATED建单、MERGED合并、DRAFT保存、IN_REVIEW送审、APPROVED批准、REJECTED驳回、WITHDRAWN撤回、ASSIGNED改派、BLOCKED受阻、RECOVERED恢复")
            String type,
            @Schema(description = "业务发生时间，ISO8601带时区")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            OffsetDateTime occurredAt,
            @Schema(description = "系统登记时间，ISO8601带时区")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            OffsetDateTime recordedAt,
            @Schema(description = "服务端固定处理说明")
            String summary,
            @Schema(description = "相关内容修订标识")
            String revisionId,
            @Schema(description = "相关审核轮次序号")
            String roundNo
    ) {
    }

    @Schema(description = "全局存量初始化只读进度")
    public record Initialization(
            @Schema(description = "SCANNING逐卡核对、SUMMARIZING登记汇总、DONE登记完成")
            String phase,
            @Schema(description = "已完成核对卡片数，精确十进制字符串")
            String checkedCount,
            @Schema(description = "尚未解决的失败总数，含失败核对卡片及发现、汇总阶段各至多一项，精确十进制字符串")
            String unresolvedFailures,
            @Schema(description = "按固定安全类别统计的当前未解决失败，无资源标识或异常原文")
            InitializationFailures failureCounts,
            @Schema(description = "最近进度时间，ISO8601带时区")
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            OffsetDateTime progressedAt
    ) {
    }

    @Schema(description = "初始化的固定失败类别及未解决数量")
    public record InitializationFailures(
            @Schema(description = "DISCOVERY_FAILED存量发现失败，0或1，精确十进制字符串")
            @JsonProperty("DISCOVERY_FAILED")
            String discoveryFailed,
            @Schema(description = "CARD_CHECK_FAILED逐卡核对失败的卡片数，精确十进制字符串")
            @JsonProperty("CARD_CHECK_FAILED")
            String cardCheckFailed,
            @Schema(description = "SUMMARY_FAILED汇总成员登记失败，0或1，精确十进制字符串")
            @JsonProperty("SUMMARY_FAILED")
            String summaryFailed
    ) {
    }
}
