package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.config.AnswerCardImpactProperties;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactWork;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** 以独立租约派生答案卡提醒，并在写入时重新核对收件人当前资格。 */
@Service
public class AnswerCardImpactNotificationService {
    private static final Logger log = LoggerFactory.getLogger(AnswerCardImpactNotificationService.class);
    private final AnswerCardImpactDeliveryTransaction transactions;
    private final AnswerCardImpactProperties properties;
    private final String owner = "impact-notification-" + UUID.randomUUID();

    public AnswerCardImpactNotificationService(AnswerCardImpactDeliveryTransaction transactions,
                                               AnswerCardImpactProperties properties) {
        this.transactions = transactions;
        this.properties = properties;
    }

    String owner() {
        return owner;
    }

    public int runOnce() {
        if (!properties.isNotificationsEnabled()) {
            return 0;
        }
        List<AnswerCardImpactWork.DeliveryClaim> claims = transactions.claim(owner);
        for (var claim : claims) {
            if (claim.takeover()) {
                log.info("答案卡提醒派生接管过期工作");
            }
            try {
                transactions.dispatch(claim.deliveryId(), owner, claim.claimToken());
            } catch (RuntimeException failure) {
                log.warn("答案卡提醒派生暂不可用，保留工作等待重试");
                try {
                    transactions.postpone(claim.deliveryId(), owner, claim.claimToken(),
                            properties.backoffSeconds(claim.attempts()));
                } catch (RuntimeException leaseLost) {
                    log.info("答案卡提醒失败处理时租约已转移");
                }
            }
        }
        return claims.size();
    }
}
