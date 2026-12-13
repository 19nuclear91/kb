package com.zhishiku.kb.app.domain.dto.health;

/** 洞察查询的最小聚合行；不包含问题原文、提问者身份或不可读资料身份。 */
public final class HealthInsightsRows {
    private HealthInsightsRows() {
    }

    /**
     * 两个独立评分维度所需的数据库计数。
     * @param activeDocuments 空间内活动文档数
     * @param stewardshipUnassigned 责任人未指定文档数
     * @param stewardshipNeedsReassign 责任人需改派文档数
     * @param stewardshipOverdue 复审逾期文档数
     * @param stewardshipDueSoon 复审即将到期文档数
     * @param stewardshipOk 维护状态正常文档数
     * @param applicabilityExpired 可读当前发布版本已届满文档数
     * @param applicabilityExpiringSoon 可读当前发布版本即将届满文档数
     * @param applicabilityEffective 可读且适用期有效文档数，包含无截止日声明
     * @param applicabilityUndeclared 可读但未声明适用期文档数
     * @param applicabilityNotYetEffective 可读但尚未生效文档数
     * @param noCurrentPublishedVersion 无当前可用发布版本的活动文档数
     * @param unreadableCurrentVersion 有当前发布版本但操作者不可读的文档数
     */
    public record ScoreFacts(
            String activeDocuments,
            String stewardshipUnassigned,
            String stewardshipNeedsReassign,
            String stewardshipOverdue,
            String stewardshipDueSoon,
            String stewardshipOk,
            String applicabilityExpired,
            String applicabilityExpiringSoon,
            String applicabilityEffective,
            String applicabilityUndeclared,
            String applicabilityNotYetEffective,
            String noCurrentPublishedVersion,
            String unreadableCurrentVersion
    ) {
        @Override
        public String toString() {
            return "HealthInsightsScoreFacts[redacted]";
        }
    }

    /**
     * 已达到提问者门槛的单主题聚合行。
     * @param topicId 稳定主题身份
     * @param name 主题当前规范化名称
     * @param enabled 主题当前启用状态
     * @param questionCount 窗口内当前归类问题总数
     * @param openQuestionCount 窗口内当前未结束问题数
     * @param distinctReporterCount 内部用于验证展示门槛的不同提问者数，不进入响应
     */
    public record TopicAggregate(
            long topicId,
            String name,
            boolean enabled,
            String questionCount,
            String openQuestionCount,
            String distinctReporterCount
    ) {
        @Override
        public String toString() {
            return "HealthInsightsTopicAggregate[redacted]";
        }
    }
}
