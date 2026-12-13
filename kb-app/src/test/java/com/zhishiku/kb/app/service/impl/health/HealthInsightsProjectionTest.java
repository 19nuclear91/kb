package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.domain.dto.health.HealthInsightsRows;
import com.zhishiku.kb.app.domain.vo.health.KnowledgeHealthInsightsVo;
import com.zhishiku.kb.app.service.health.HealthFailure;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HealthInsightsProjectionTest {
    @Test
    void dimensionMeansAreEquallyWeightedAndRoundedToOneDecimal() {
        var facts = facts("4", "1", "0", "1", "1", "1", "1", "1", "2", "0", "0", "0", "0");

        var score = HealthInsightsProjection.score(facts);

        assertThat(score.status()).isEqualTo(KnowledgeHealthInsightsVo.ScoreStatus.AVAILABLE);
        assertThat(score.value()).isEqualByComparingTo(new BigDecimal("50.0"));
        assertThat(score.applicabilityCoverage()).isEqualTo(KnowledgeHealthInsightsVo.CoverageGrade.BROAD);
    }

    @Test
    void applicabilityOnlyAndEmptyDimensionsDoNotInventHealthyObservations() {
        var applicabilityOnly = HealthInsightsProjection.score(
                facts("0", "0", "0", "0", "0", "0", "0", "0", "0", "0", "0", "0", "0"));
        assertThat(applicabilityOnly.status()).isEqualTo(KnowledgeHealthInsightsVo.ScoreStatus.NO_EVALUABLE_SIGNAL);
        assertThat(applicabilityOnly.value()).isNull();
        assertThat(applicabilityOnly.applicabilityCoverage()).isNull();

        var noApplicability = HealthInsightsProjection.score(
                facts("2", "1", "0", "0", "0", "1", "0", "0", "0", "1", "0", "1", "0"));
        assertThat(noApplicability.value()).isEqualByComparingTo(new BigDecimal("50.0"));
        assertThat(noApplicability.applicabilityCoverage()).isEqualTo(KnowledgeHealthInsightsVo.CoverageGrade.LIMITED);
        assertThat(noApplicability.explanation()).contains("没有纳入适用期维度");
    }

    @Test
    void coverageBoundariesAreExactAndDoNotExposeHiddenCounts() {
        var broad = HealthInsightsProjection.score(
                facts("10", "0", "0", "0", "0", "10", "0", "0", "8", "2", "0", "0", "0"));
        var partial = HealthInsightsProjection.score(
                facts("10", "0", "0", "0", "0", "10", "0", "0", "5", "5", "0", "0", "0"));
        var limited = HealthInsightsProjection.score(
                facts("10", "0", "0", "0", "0", "10", "0", "0", "4", "6", "0", "0", "0"));

        assertThat(broad.applicabilityCoverage()).isEqualTo(KnowledgeHealthInsightsVo.CoverageGrade.BROAD);
        assertThat(partial.applicabilityCoverage()).isEqualTo(KnowledgeHealthInsightsVo.CoverageGrade.PARTIAL);
        assertThat(limited.applicabilityCoverage()).isEqualTo(KnowledgeHealthInsightsVo.CoverageGrade.LIMITED);
        assertThat(Arrays.stream(KnowledgeHealthInsightsVo.Score.class.getRecordComponents())
                .map(component -> component.getName()))
                .containsExactly("status", "value", "applicabilityCoverage", "explanation")
                .doesNotContain("activeDocuments", "evaluableDocuments", "coveragePercentage");
    }

    @Test
    void maximumDatabaseCountsRemainExactAndOverflowOrMalformedCountsFailClosed() {
        String maximum = Long.toString(Long.MAX_VALUE);
        var score = HealthInsightsProjection.score(
                facts(maximum, "0", "0", "0", "0", maximum, "0", "0", "0", maximum,
                        "0", "0", "0"));

        assertThat(score.value()).isEqualByComparingTo(new BigDecimal("100.0"));
        assertThat(score.applicabilityCoverage()).isEqualTo(KnowledgeHealthInsightsVo.CoverageGrade.LIMITED);
        assertThatThrownBy(() -> HealthInsightsProjection.score(
                facts("9223372036854775808", "0", "0", "0", "0", "0", "0", "0", "0", "0",
                        "0", "0", "0")))
                .isInstanceOf(HealthFailure.class);
    }

    @Test
    void topicProjectionKeepsOnlyValidThresholdedCurrentAggregates() {
        var rows = List.of(new HealthInsightsRows.TopicAggregate(9007199254740993L, "稳定主题", false,
                "7", "4", "3"));

        var projected = HealthInsightsProjection.topics(rows);

        assertThat(projected).containsExactly(new KnowledgeHealthInsightsVo.Topic("9007199254740993", "稳定主题",
                false, "7", "4"));
        assertThatThrownBy(() -> HealthInsightsProjection.topics(List.of(new HealthInsightsRows.TopicAggregate(
                1, "不得披露", true, "2", "1", "2"))))
                .isInstanceOf(HealthFailure.class);
    }

    @Test
    void inconsistentAggregateFactsNeverTurnIntoHealthyOrEmptySuccess() {
        assertThatThrownBy(() -> HealthInsightsProjection.score(
                facts("3", "1", "0", "0", "0", "1", "0", "0", "1", "0", "0", "0", "0")))
                .isInstanceOf(HealthFailure.class);
        assertThatThrownBy(() -> HealthInsightsProjection.topics(List.of(new HealthInsightsRows.TopicAggregate(
                1, "重复主题", true, "4", "5", "3"))))
                .isInstanceOf(HealthFailure.class);
    }

    private static HealthInsightsRows.ScoreFacts facts(String active, String unassigned, String needsReassign,
                                                       String overdue, String dueSoon, String ok, String expired,
                                                       String expiring, String effective, String undeclared,
                                                       String notYetEffective, String noVersion, String unreadable) {
        return new HealthInsightsRows.ScoreFacts(active, unassigned, needsReassign, overdue, dueSoon, ok,
                expired, expiring, effective, undeclared, notYetEffective, noVersion, unreadable);
    }
}
