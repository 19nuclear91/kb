package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.notification.model.NotificationRow;
import com.zhishiku.kb.app.notification.model.NotificationTarget;
import com.zhishiku.kb.app.notification.model.NotificationType;
import com.zhishiku.kb.app.notification.service.NotificationTargetResolver;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.Set;

/** 按当前待办职责和已提交提醒工作解析答案卡通知目标。 */
@Component
public class AnswerCardImpactNotificationTargets implements NotificationTargetResolver {
    @Override
    public Set<NotificationType> types() {
        return Set.of(NotificationType.ANSWER_CARD_IMPACT_REVIEW,
                NotificationType.ANSWER_CARD_IMPACT_REASSIGN, NotificationType.ANSWER_CARD_IMPACT_SUMMARY);
    }

    @Override
    public Optional<NotificationTarget> resolve(NotificationRow row) {
        var fact = row.impact();
        if (fact == null || fact.deliveryId() == null || !Long.valueOf(row.recipientUserId()).equals(fact.recipientUserId())
                || !fact.notified() || !fact.visible() || row.gap() != null || row.knowledge() != null
                || row.documentId() != null || row.versionId() != null || row.reviewId() != null || row.commentId() != null) {
            return Optional.empty();
        }
        return switch (row.type()) {
            case "ANSWER_CARD_IMPACT_REVIEW" -> "REVIEW".equals(fact.kind()) && fact.taskId() != null
                    && fact.epoch() != null && fact.signal() != null
                    ? Optional.of(NotificationTarget.answerCardImpact(fact.taskId())) : Optional.empty();
            case "ANSWER_CARD_IMPACT_REASSIGN" -> "REASSIGN".equals(fact.kind()) && fact.taskId() != null
                    && fact.spaceId() != null && fact.epoch() != null
                    ? Optional.of(NotificationTarget.answerCardManagement(fact.spaceId())) : Optional.empty();
            case "ANSWER_CARD_IMPACT_SUMMARY" -> "SUMMARY".equals(fact.kind()) && fact.taskId() == null
                    && fact.spaceId() == null && fact.epoch() != null
                    ? Optional.of(NotificationTarget.answerCardImpactList()) : Optional.empty();
            default -> Optional.empty();
        };
    }
}
