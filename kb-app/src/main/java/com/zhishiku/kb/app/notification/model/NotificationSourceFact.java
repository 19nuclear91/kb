package com.zhishiku.kb.app.notification.model;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** 协作、问题、订阅与答案卡提醒共用的收件箱事实；每条通知仅有一个来源。 */
public record NotificationSourceFact(
        UUID eventId,
        UUID gapEventId,
        UUID knowledgeDeliveryId,
        UUID impactDeliveryId,
        Instant readAt
) {
    public NotificationSourceFact {
        int sources = (eventId == null ? 0 : 1) + (gapEventId == null ? 0 : 1)
                + (knowledgeDeliveryId == null ? 0 : 1) + (impactDeliveryId == null ? 0 : 1);
        if (sources != 1) {
            throw new IllegalArgumentException("Notification requires exactly one source");
        }
    }

    public NotificationSourceFact(UUID eventId, UUID gapEventId, Instant readAt) {
        this(eventId, gapEventId, null, readAt);
    }

    public NotificationSourceFact(UUID eventId, UUID gapEventId, UUID knowledgeDeliveryId, Instant readAt) {
        this(eventId, gapEventId, knowledgeDeliveryId, null, readAt);
    }

    public NotificationSourceFact markRead(Instant now) {
        Objects.requireNonNull(now);
        if (readAt != null) {
            return this;
        }
        return new NotificationSourceFact(eventId, gapEventId, knowledgeDeliveryId, impactDeliveryId, now);
    }
}
