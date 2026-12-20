package com.zhishiku.kb.app.domain.dto.answercard;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/** 影响查询 Mapper 的最小授权投影，不包含答案正文或审核意见。 */
public final class AnswerCardImpactRows {
    private AnswerCardImpactRows() {
    }

    public record Task(
            long taskId,
            long cardId,
            long spaceId,
            String question,
            String status,
            long baseRevisionId,
            int changeCount,
            OffsetDateTime firstImpactAt,
            OffsetDateTime lastImpactAt,
            boolean initialized,
            OffsetDateTime createdAt,
            String blocker,
            Long completedRevisionId,
            Long completedRoundNo,
            OffsetDateTime completedAt,
            boolean reviewSourceChanged,
            Long responsibleId,
            String responsibleName,
            String completedAvailability,
            String matchedChangeTypes
    ) {
    }

    public record Source(
            long taskId,
            long documentId,
            String title,
            long originalVersionId,
            int originalVersionNo,
            long targetVersionId,
            int targetVersionNo,
            long originalApplicabilityVersion,
            long targetApplicabilityVersion,
            int changeCount,
            OffsetDateTime firstImpactAt,
            OffsetDateTime lastImpactAt,
            boolean initialized,
            String changeTypes,
            LocalDate originalFrom,
            String originalUntilKind,
            LocalDate originalUntil,
            LocalDate targetFrom,
            String targetUntilKind,
            LocalDate targetUntil
    ) {
    }

    public record Change(
            long changeId,
            long cursorPosition,
            long documentId,
            String changeType,
            OffsetDateTime eventAt,
            OffsetDateTime recordedAt,
            Long baseVersionId,
            Long targetVersionId,
            Long baseApplicabilityVersion,
            Long targetApplicabilityVersion,
            boolean initialized
    ) {
    }

    public record History(
            long historyId,
            String type,
            OffsetDateTime occurredAt,
            OffsetDateTime recordedAt,
            String summary,
            Long revisionId,
            Long roundNo
    ) {
    }

    public record Count(
            String status,
            long count
    ) {
    }

    public record Initialization(
            String phase,
            long cut,
            long ceiling,
            long cursorId,
            long checkedCount,
            long unresolvedFailures,
            long discoveryFailures,
            long cardCheckFailures,
            long summaryFailures,
            OffsetDateTime progressedAt
    ) {
    }
}
