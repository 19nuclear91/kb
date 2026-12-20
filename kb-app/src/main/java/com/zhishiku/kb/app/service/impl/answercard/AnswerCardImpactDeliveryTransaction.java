package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.config.AnswerCardImpactProperties;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactWork;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardImpactWorkMapper;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 每次领取、派生或退避使用独立短事务，故障不会污染重试事务。 */
@Service
public class AnswerCardImpactDeliveryTransaction {
    private final AnswerCardImpactWorkMapper mapper;
    private final AnswerCardImpactProperties properties;

    public AnswerCardImpactDeliveryTransaction(AnswerCardImpactWorkMapper mapper,
                                               AnswerCardImpactProperties properties) {
        this.mapper = mapper;
        this.properties = properties;
    }

    @Transactional(timeout = 5)
    public List<AnswerCardImpactWork.DeliveryClaim> claim(String owner) {
        var claims = mapper.claimDeliveries(owner, properties.getClaimLimit(), properties.getLeaseSeconds());
        if (claims == null || claims.size() > properties.getClaimLimit()) {
            throw new IllegalStateException("答案卡提醒工作领取结果不可用");
        }
        return claims;
    }

    @Transactional(timeout = 8)
    public void dispatch(UUID deliveryId, String owner, long token) {
        if (mapper.lockDeliveryTarget(deliveryId, owner, token) != 1
                || mapper.dispatchDelivery(deliveryId, owner, token) != 1) {
            throw new AnswerCardImpactLeaseLost();
        }
    }

    @Transactional(timeout = 5)
    public void postpone(UUID deliveryId, String owner, long token, int delaySeconds) {
        if (mapper.postponeDelivery(deliveryId, owner, token, delaySeconds) != 1) {
            throw new AnswerCardImpactLeaseLost();
        }
    }
}
