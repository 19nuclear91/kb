package com.zhishiku.kb.app.config;

import com.zhishiku.kb.app.service.impl.answercard.AnswerCardImpactNotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 提醒派生服从全局通知开关，事实登记与读取不受该调度开关影响。 */
@Component
@ConditionalOnProperty(prefix = "kb.notification", name = "derivation-enabled", havingValue = "true", matchIfMissing = true)
public class AnswerCardImpactNotificationScheduler {
    private static final Logger log = LoggerFactory.getLogger(AnswerCardImpactNotificationScheduler.class);
    private final AnswerCardImpactNotificationService notifications;
    private final AnswerCardImpactProperties properties;

    public AnswerCardImpactNotificationScheduler(AnswerCardImpactNotificationService notifications,
                                                 AnswerCardImpactProperties properties) {
        this.notifications = notifications;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${kb.answer-card.impact.scan-delay-ms:5000}")
    public void run() {
        try {
            if (properties.isEnabled()) {
                notifications.runOnce();
            }
        } catch (RuntimeException failure) {
            log.warn("答案卡提醒派生轮次暂不可用");
        }
    }
}
