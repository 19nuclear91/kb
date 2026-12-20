package com.zhishiku.kb.app.config;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 答案卡依据变更分析的有界批次、租约和恢复开关。 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "kb.answer-card.impact")
public class AnswerCardImpactProperties {
    private boolean enabled = true;
    private boolean analysisEnabled = true;
    private boolean initializationEnabled = true;
    private boolean qualificationEnabled = true;
    private boolean notificationsEnabled = true;
    private long scanDelayMs = 5000;
    private long metricsDelayMs = 30000;
    private int claimLimit = 10;
    private int candidateBatchSize = 50;
    private int maxBatchesPerWork = 5;
    private int qualificationLimit = 50;
    private int qualificationIntervalSeconds = 300;
    private int leaseSeconds = 60;
    private int backoffInitialSeconds = 30;
    private int backoffMaxSeconds = 900;

    @PostConstruct
    public void validate() {
        if (scanDelayMs < 1000 || scanDelayMs > 3600000 || metricsDelayMs < 5000 || metricsDelayMs > 3600000
                || claimLimit < 1 || claimLimit > 100
                || candidateBatchSize < 1 || candidateBatchSize > 200 || maxBatchesPerWork < 1 || maxBatchesPerWork > 20
                || qualificationLimit < 1 || qualificationLimit > 200
                || qualificationIntervalSeconds < 30 || qualificationIntervalSeconds > 86400
                || leaseSeconds < 30 || leaseSeconds > 3600 || backoffInitialSeconds < 1
                || backoffMaxSeconds < backoffInitialSeconds || backoffMaxSeconds > 86400) {
            throw new IllegalStateException("kb.answer-card.impact 配置超出允许范围");
        }
    }

    public int backoffSeconds(int attempts) {
        long delay = backoffInitialSeconds;
        for (int index = 0; index < attempts && delay < backoffMaxSeconds; index++) {
            delay = Math.min(delay * 2, backoffMaxSeconds);
        }
        return (int) Math.min(delay, backoffMaxSeconds);
    }
}
