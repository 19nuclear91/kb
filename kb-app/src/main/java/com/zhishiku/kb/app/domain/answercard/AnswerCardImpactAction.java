package com.zhishiku.kb.app.domain.answercard;

import java.time.OffsetDateTime;

/** kb_answer_card_impact_action 表：固定答案依据变更期间的卡片动作顺序。 */
public record AnswerCardImpactAction(
        /** 所属卡片稳定标识。 */
        long cardId,
        /** 本次操作提交后的卡片并发版本。 */
        long cardVersion,
        /** 操作前已发布修订标识，首次发布前为空。 */
        Long baseRevisionId,
        /** 内容操作所在的草稿分支标识，改派时为空。 */
        Long branchId,
        /** 本次内容动作关联的精确修订标识。 */
        Long revisionId,
        /** 本次审核动作关联的轮次标识。 */
        Long reviewId,
        /** 动作类别：DRAFT、IN_REVIEW、APPROVED、REJECTED、WITHDRAWN 或 ASSIGNED。 */
        String kind,
        /** 本次操作后的责任人标识，未设置时为空。 */
        Long responsibleId,
        /** 获取卡片与来源锁后读取的知识事务顺序位置。 */
        long sourceCut,
        /** 原卡片操作提交时间，带时区。 */
        OffsetDateTime occurredAt
) {
}
