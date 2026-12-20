package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactWork;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardImpactWorkMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnswerCardImpactMetricsTest {
    @Test
    void scrapeReadsCachedLowCardinalitySnapshotOnly() {
        var mapper = mock(AnswerCardImpactWorkMapper.class);
        var registry = new SimpleMeterRegistry();
        var metrics = new AnswerCardImpactMetrics(mapper, registry);
        when(mapper.backlog()).thenReturn(new AnswerCardImpactWork.Backlog(3, 4, 5, 9, 1, 2, 2, 0, 1, 7, 8,
                OffsetDateTime.now()));

        metrics.sample();
        clearInvocations(mapper);

        assertThat(registry.get("kb.answer_card.impact.backlog").tag("stage", "event").gauge().value()).isEqualTo(3);
        assertThat(registry.get("kb.answer_card.impact.failed").gauge().value()).isEqualTo(6);
        assertThat(registry.get("kb.answer_card.impact.backlog").tag("stage", "discovery").gauge().value()).isEqualTo(9);
        assertThat(registry.get("kb.answer_card.impact.stage.failed").tags("stage", "event", "category", "ANALYSIS_FAILED")
                .gauge().value()).isEqualTo(2);
        assertThat(registry.get("kb.answer_card.impact.stage.failed").tags("stage", "delivery", "category", "DERIVATION_FAILED")
                .gauge().value()).isEqualTo(1);
        assertThat(registry.find("kb.answer_card.impact.stage.failed").gauges()).hasSize(5);
        assertThat(registry.get("kb.answer_card.impact.takeovers").gauge().value()).isEqualTo(7);
        assertThat(registry.get("kb.answer_card.impact.snapshot.available").gauge().value()).isEqualTo(1);
        registry.getMeters().forEach(meter -> meter.measure().forEach(measurement -> assertThat(measurement.getValue()).isFinite()));
        verify(mapper, never()).backlog();
    }

    @Test
    void failedSampleMarksUnavailableAndKeepsLastReliableBacklog() {
        var mapper = mock(AnswerCardImpactWorkMapper.class);
        var registry = new SimpleMeterRegistry();
        var metrics = new AnswerCardImpactMetrics(mapper, registry);
        when(mapper.backlog()).thenReturn(new AnswerCardImpactWork.Backlog(2, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1,
                OffsetDateTime.now())).thenThrow(new IllegalStateException("offline"));

        metrics.sample();
        metrics.sample();

        assertThat(metrics.available()).isFalse();
        assertThat(registry.get("kb.answer_card.impact.backlog").tag("stage", "event").gauge().value()).isEqualTo(2);
        assertThat(registry.get("kb.answer_card.impact.snapshot.available").gauge().value()).isZero();
        assertThat(registry.get("kb.answer_card.impact.stage.failed").tag("category", "ANALYSIS_FAILED").gauge().value()).isOne();
    }
}
