package com.zhishiku.kb.app.config;

import com.zhishiku.kb.app.service.impl.answercard.AnswerCardImpactAnalysisService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 调度壳与来源登记解耦；内部分析和初始化开关分别控制后台阶段。 */
@Component
@ConditionalOnProperty(prefix = "kb.answer-card.impact", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AnswerCardImpactScheduler {
    private static final Logger log = LoggerFactory.getLogger(AnswerCardImpactScheduler.class);
    private final AnswerCardImpactAnalysisService analysis;
    private final AnswerCardImpactProperties properties;

    public AnswerCardImpactScheduler(AnswerCardImpactAnalysisService analysis, AnswerCardImpactProperties properties) {
        this.analysis = analysis;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${kb.answer-card.impact.scan-delay-ms:5000}")
    public void run() {
        try {
            analysis.runOnce();
        } catch (RuntimeException failure) {
            log.warn("答案卡影响分析轮次暂不可用");
        }
    }
}
