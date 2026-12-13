package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.config.HealthScanProperties;
import com.zhishiku.kb.app.embedding.service.EmbeddingControlService;
import com.zhishiku.kb.app.mapper.health.HealthScanMapper;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.common.embedding.EmbeddingClientRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 检查扫描配置、激活 profile 和目标空间的实际索引代次；不执行向量模型调用。 */
@Service
@RequiredArgsConstructor
public class HealthScanReadiness {
    private final HealthScanProperties properties;
    private final EmbeddingControlService embedding;
    private final EmbeddingClientRegistry clients;
    private final HealthScanMapper mapper;

    @Transactional(readOnly = true, timeout = 3)
    public HealthScanAdmissionPolicy.Plan require(long spaceId) {
        if (spaceId <= 0) {
            throw HealthFailure.invalid();
        }
        if (properties.configuredMinCosineSimilarity().isEmpty()) {
            throw HealthFailure.unavailable();
        }
        try {
            var control = embedding.lockShared();
            var profile = control.active()
                    ? clients.find(control.activeProfileId(), control.activeFingerprint())
                            .map(client -> client.profile()).orElse(null)
                    : null;
            var plan = HealthScanAdmissionPolicy.requireProfile(properties, control, profile);
            if (!mapper.hasMatchingCurrentIndex(spaceId, plan.embeddingProfileId(),
                    plan.embeddingFingerprint(), plan.embeddingEpoch())) {
                throw HealthFailure.unavailable();
            }
            return plan;
        } catch (HealthFailure expected) {
            throw expected;
        } catch (RuntimeException unavailable) {
            throw HealthFailure.unavailable();
        }
    }
}
