package com.zhishiku.kb.app.domain.dto.answercard;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 答案卡来源分析队列的租约与分页投影。 */
public final class AnswerCardImpactWork {
    private AnswerCardImpactWork() {
    }

    /** 实时事件的领取凭据，游标指向最后一个已提交批次的原发布修订。 */
    public record Claim(
            long workId,
            long eventPosition,
            long afterRevisionId,
            long claimToken,
            int attempts,
            boolean takeover
    ) {
    }

    /** 一个事件在一个卡片原修订区间中的唯一候选。 */
    public record Candidate(
            long cardId,
            long baseRevisionId
    ) {
    }

    /** 不含卡片正文的不可变来源事件。 */
    public record SourceEvent(
            long eventPosition,
            long documentId,
            long targetVersionId,
            long applicability,
            String kind,
            OffsetDateTime occurredAt
    ) {
    }

    /** 已领取的唯一存量卡片核对项。 */
    public record BootstrapClaim(
            long workId,
            long cardId,
            long claimToken,
            int attempts,
            boolean takeover
    ) {
    }

    /** 已领取的提醒派生工作；源身份不包含答案正文或权限快照。 */
    public record DeliveryClaim(
            UUID deliveryId,
            long claimToken,
            int attempts,
            boolean takeover
    ) {
    }

    /** 低基数后台观测快照，不包含任何资源或人员标识。 */
    public record Backlog(
            long events,
            long bootstrapCards,
            long deliveries,
            long undiscovered,
            long discoveryFailures,
            long analysisFailures,
            long cardCheckFailures,
            long summaryFailures,
            long deliveryFailures,
            long takeovers,
            double oldestSeconds,
            OffsetDateTime sampledAt
    ) {
        public long failed() {
            return discoveryFailures + analysisFailures + cardCheckFailures + summaryFailures + deliveryFailures;
        }
    }

    /** 需要保存的变更工作事实，不包含正文或授权快照。 */
    public record Event(
            long eventPosition,
            long cardId,
            long baseRevisionId,
            long targetVersionId,
            long applicability,
            String kind,
            OffsetDateTime occurredAt
    ) {
    }
}
