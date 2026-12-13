package com.zhishiku.kb.app.domain.vo.health;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** 单空间评分与主题聚合洞察；不返回问题正文、提问者身份或隐藏资料数量。 */
@Schema(name = "KnowledgeHealthInsights", description = "单空间只读健康评分和达标知识主题聚合")
public record KnowledgeHealthInsightsVo(
        @Schema(description = "洞察协议版本，固定为 KNOWLEDGE_HEALTH_INSIGHTS_V1")
        String definitionVersion,
        @Schema(description = "当前洞察空间ID，正十进制字符串")
        String spaceId,
        @Schema(description = "数据库本次洞察统计时间，带时区偏移的 ISO-8601 时间")
        OffsetDateTime asOf,
        @Schema(description = "本次统计业务日期，yyyy-MM-dd")
        LocalDate asOfDate,
        @Schema(description = "部署固定的业务地区时区")
        String businessTimeZone,
        @Schema(description = "主题聚合窗口，包含起止日期且连续90个业务日")
        DateWindow topicWindow,
        @Schema(description = "本次聚合使用的全局主题目录修订号，非负十进制字符串")
        String topicCatalogRevision,
        @Schema(description = "当前空间可评估维护信号的等权评分与适用期覆盖等级")
        Score score,
        @ArraySchema(schema = @Schema(implementation = Topic.class),
                arraySchema = @Schema(description = "只包含至少有三位不同提问者的当前主题聚合"))
        List<Topic> topics
) {
    public KnowledgeHealthInsightsVo {
        topics = List.copyOf(topics);
    }

    @Schema(name = "KnowledgeHealthInsightsDateWindow", description = "连续业务日期窗口，包含首尾日期")
    public record DateWindow(
            @Schema(description = "窗口首日，yyyy-MM-dd；距本次业务日期89天")
            LocalDate fromDate,
            @Schema(description = "窗口末日，yyyy-MM-dd；即本次业务日期")
            LocalDate throughDate,
            @Schema(description = "窗口内连续业务日数，固定为90")
            int days
    ) {
    }

    @Schema(name = "KnowledgeHealthInsightsScore", description = "维护信号与可读适用期的等权健康评分")
    public record Score(
            @Schema(description = "评分状态：AVAILABLE表示有可评估信号，NO_EVALUABLE_SIGNAL表示没有可评估项")
            ScoreStatus status,
            @Schema(description = "0至100的一位小数评分；没有可评估项时为空", nullable = true, example = "87.5")
            BigDecimal value,
            @Schema(description = "当前可评估适用期范围的定性覆盖：BROAD不少于80%、PARTIAL不少于50%、LIMITED低于50%；无活动文档时为空", nullable = true)
            CoverageGrade applicabilityCoverage,
            @Schema(description = "固定评分口径说明；评分不代表资料正文正确性")
            String explanation
    ) {
    }

    @Schema(description = "评分可用性：AVAILABLE有可评估信号；NO_EVALUABLE_SIGNAL无可评估信号")
    public enum ScoreStatus {
        AVAILABLE,
        NO_EVALUABLE_SIGNAL
    }

    @Schema(description = "适用期覆盖档位：BROAD不少于80%，PARTIAL不少于50%且低于80%，LIMITED低于50%")
    public enum CoverageGrade {
        BROAD,
        PARTIAL,
        LIMITED
    }

    @Schema(name = "KnowledgeHealthInsightsTopic", description = "达到隐私门槛的当前主题聚合，不包含提问者或问题标识")
    public record Topic(
            @Schema(description = "稳定主题ID，正十进制字符串")
            String topicId,
            @Schema(description = "主题当前名称")
            String name,
            @Schema(description = "主题当前是否启用；停用主题仍可能保留历史需求聚合")
            boolean enabled,
            @Schema(description = "窗口内当前归类的问题总数，非负十进制字符串")
            String questionCount,
            @Schema(description = "窗口内尚未结束的问题数，非负十进制字符串")
            String openQuestionCount
    ) {
    }
}
