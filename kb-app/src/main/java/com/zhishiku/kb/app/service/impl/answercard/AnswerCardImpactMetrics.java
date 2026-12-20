package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactWork;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardImpactWorkMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.function.ToLongFunction;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 定期采样答案卡后台积压；抓取指标不查数据库，失败保留最近一次有效数值。 */
@Service
public class AnswerCardImpactMetrics {
    private final AnswerCardImpactWorkMapper mapper;
    private volatile AnswerCardImpactWork.Backlog snapshot;
    private volatile boolean available;

    public AnswerCardImpactMetrics(AnswerCardImpactWorkMapper mapper, MeterRegistry registry) {
        this.mapper = mapper;
        for (String stage : Set.of("event", "bootstrap", "delivery", "discovery")) {
            Gauge.builder("kb.answer_card.impact.backlog", this, value -> value.pending(stage))
                    .tag("stage", stage).register(registry);
        }
        Gauge.builder("kb.answer_card.impact.failed", this, value -> value.count("failed")).register(registry);
        failure(registry, "event", "ANALYSIS_FAILED", AnswerCardImpactWork.Backlog::analysisFailures);
        failure(registry, "bootstrap", "DISCOVERY_FAILED", AnswerCardImpactWork.Backlog::discoveryFailures);
        failure(registry, "bootstrap", "CARD_CHECK_FAILED", AnswerCardImpactWork.Backlog::cardCheckFailures);
        failure(registry, "bootstrap", "SUMMARY_FAILED", AnswerCardImpactWork.Backlog::summaryFailures);
        failure(registry, "delivery", "DERIVATION_FAILED", AnswerCardImpactWork.Backlog::deliveryFailures);
        Gauge.builder("kb.answer_card.impact.takeovers", this, value -> value.count("takeovers")).register(registry);
        Gauge.builder("kb.answer_card.impact.oldest.age.seconds", this, value -> value.oldest()).register(registry);
        Gauge.builder("kb.answer_card.impact.snapshot.available", this, value -> value.available ? 1 : 0).register(registry);
        Gauge.builder("kb.answer_card.impact.snapshot.timestamp", this, value -> value.timestamp()).register(registry);
    }

    private void failure(MeterRegistry registry, String stage, String category,
                         ToLongFunction<AnswerCardImpactWork.Backlog> count) {
        Gauge.builder("kb.answer_card.impact.stage.failed", this, metrics -> {
            var current = metrics.snapshot;
            return current == null ? Double.NaN : count.applyAsLong(current);
        }).tag("stage", stage).tag("category", category).register(registry);
    }

    @Scheduled(fixedDelayString = "${kb.answer-card.impact.metrics-delay-ms:30000}")
    public void sample() {
        try {
            var current = mapper.backlog();
            if (current == null || current.events() < 0 || current.bootstrapCards() < 0 || current.deliveries() < 0
                    || current.undiscovered() < 0 || current.analysisFailures() < 0 || current.deliveryFailures() < 0
                    || current.cardCheckFailures() < 0 || current.discoveryFailures() < 0 || current.summaryFailures() < 0
                    || current.discoveryFailures() > 1 || current.summaryFailures() > 1
                    || current.analysisFailures() > current.events() || current.deliveryFailures() > current.deliveries()
                    || current.cardCheckFailures() > current.bootstrapCards()
                    || current.failed() < 0 || current.takeovers() < 0 || !Double.isFinite(current.oldestSeconds())
                    || current.oldestSeconds() < 0 || current.sampledAt() == null
                    || current.sampledAt().isAfter(OffsetDateTime.now().plusSeconds(60))) {
                throw new IllegalStateException("答案卡影响观测快照不可用");
            }
            snapshot = current;
            available = true;
        } catch (RuntimeException failure) {
            available = false;
        }
    }

    private double pending(String stage) {
        var current = snapshot;
        if (current == null) {
            return Double.NaN;
        }
        return switch (stage) {
            case "event" -> current.events();
            case "discovery" -> current.undiscovered();
            case "bootstrap" -> current.bootstrapCards();
            default -> current.deliveries();
        };
    }

    private double count(String field) {
        var current = snapshot;
        if (current == null) {
            return Double.NaN;
        }
        return "failed".equals(field) ? current.failed() : current.takeovers();
    }

    private double oldest() {
        var current = snapshot;
        return current == null ? Double.NaN : current.oldestSeconds();
    }

    private double timestamp() {
        var current = snapshot;
        return current == null ? Double.NaN : current.sampledAt().toEpochSecond();
    }

    boolean available() {
        return available;
    }
}
