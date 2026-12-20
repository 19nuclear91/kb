package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.notification.model.ImpactNotificationFact;
import com.zhishiku.kb.app.notification.model.NotificationRow;
import com.zhishiku.kb.app.notification.model.NotificationTarget;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AnswerCardImpactNotificationTargetsTest {
    private final AnswerCardImpactNotificationTargets targets = new AnswerCardImpactNotificationTargets();

    @Test
    void resolvesOnlyTheMinimalTargetAllowedByEachDeliveryKind() {
        assertThat(targets.resolve(row("ANSWER_CARD_IMPACT_REVIEW",
                new ImpactNotificationFact(UUID.randomUUID(), "REVIEW", 9007199254740993L, 3L,
                        7L, 4L, 8L, true, true))))
                .contains(NotificationTarget.answerCardImpact(9007199254740993L));
        assertThat(targets.resolve(row("ANSWER_CARD_IMPACT_REASSIGN",
                new ImpactNotificationFact(UUID.randomUUID(), "REASSIGN", 9007199254740995L, 9L,
                        7L, 6L, null, true, true))))
                .contains(NotificationTarget.answerCardManagement(9L));
        assertThat(targets.resolve(row("ANSWER_CARD_IMPACT_SUMMARY",
                new ImpactNotificationFact(UUID.randomUUID(), "SUMMARY", null, null,
                        7L, 1L, 0L, true, true))))
                .contains(NotificationTarget.answerCardImpactList());
    }

    @Test
    void rejectsStaleVisibilityWrongRecipientKindAndCrossPurposeFields() {
        var review = new ImpactNotificationFact(UUID.randomUUID(), "REVIEW", 9L, 3L, 7L, 1L, 1L, true, true);
        var hidden = new ImpactNotificationFact(review.deliveryId(), review.kind(), review.taskId(), review.spaceId(),
                review.recipientUserId(), review.epoch(), review.signal(), true, false);
        var uncommitted = new ImpactNotificationFact(review.deliveryId(), review.kind(), review.taskId(), review.spaceId(),
                review.recipientUserId(), review.epoch(), review.signal(), false, true);
        var foreign = new ImpactNotificationFact(review.deliveryId(), review.kind(), review.taskId(), review.spaceId(),
                8L, review.epoch(), review.signal(), true, true);
        assertThat(targets.resolve(row("ANSWER_CARD_IMPACT_REVIEW", hidden))).isEmpty();
        assertThat(targets.resolve(row("ANSWER_CARD_IMPACT_REVIEW", uncommitted))).isEmpty();
        assertThat(targets.resolve(row("ANSWER_CARD_IMPACT_REVIEW", foreign))).isEmpty();
        assertThat(targets.resolve(row("ANSWER_CARD_IMPACT_REASSIGN", review))).isEmpty();
        assertThat(targets.resolve(row("ANSWER_CARD_IMPACT_SUMMARY", review))).isEmpty();
    }

    private static NotificationRow row(String type, ImpactNotificationFact fact) {
        return new NotificationRow(1, UUID.randomUUID(), 7L, type, Instant.EPOCH, null,
                null, null, null, null, false, false, false, false, null, null, false, null, null, null,
                null, false, false, null, null, fact);
    }
}
