package com.zhishiku.kb.app.domain.dto.answercard;

import com.zhishiku.kb.app.service.answercard.AnswerCardFailure;
import java.util.Set;

/** 答案卡影响查询的严格分页条件。 */
public record AnswerCardImpactPageInput(
        Long spaceId,
        String status,
        int limit,
        String cursor
) {
    private static final Set<String> STATUSES = Set.of("PENDING", "EDITING", "IN_REVIEW", "BLOCKED", "COMPLETED");

    public AnswerCardImpactPageInput {
        if (spaceId != null && spaceId <= 0 || status != null && !STATUSES.contains(status)
                || limit < 1 || limit > 100 || cursor != null && cursor.length() > 4096) {
            throw AnswerCardFailure.invalid();
        }
    }
}
