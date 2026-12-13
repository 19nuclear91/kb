package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.domain.dto.health.HealthInsightsRows;
import com.zhishiku.kb.app.domain.vo.health.KnowledgeHealthInsightsVo;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicInputs;
import com.zhishiku.kb.app.service.health.HealthFailure;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 校验数据库聚合守恒关系后计算有界评分并过滤内部隐私门槛计数。 */
public final class HealthInsightsProjection {
    private static final BigInteger THREE = BigInteger.valueOf(3);
    private static final BigInteger FIFTY = BigInteger.valueOf(50);
    private static final BigInteger EIGHTY = BigInteger.valueOf(80);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private HealthInsightsProjection() {
    }

    public static KnowledgeHealthInsightsVo.Score score(HealthInsightsRows.ScoreFacts facts) {
        if (facts == null) {
            throw HealthFailure.unavailable();
        }
        BigInteger active = count(facts.activeDocuments());
        BigInteger unassigned = count(facts.stewardshipUnassigned());
        BigInteger needsReassign = count(facts.stewardshipNeedsReassign());
        BigInteger overdue = count(facts.stewardshipOverdue());
        BigInteger dueSoon = count(facts.stewardshipDueSoon());
        BigInteger stewardshipOk = count(facts.stewardshipOk());
        BigInteger expired = count(facts.applicabilityExpired());
        BigInteger expiring = count(facts.applicabilityExpiringSoon());
        BigInteger effective = count(facts.applicabilityEffective());
        BigInteger undeclared = count(facts.applicabilityUndeclared());
        BigInteger notYetEffective = count(facts.applicabilityNotYetEffective());
        BigInteger noVersion = count(facts.noCurrentPublishedVersion());
        BigInteger unreadable = count(facts.unreadableCurrentVersion());

        BigInteger stewardshipTotal = unassigned.add(needsReassign).add(overdue).add(dueSoon).add(stewardshipOk);
        BigInteger applicabilityTotal = expired.add(expiring).add(effective).add(undeclared).add(notYetEffective);
        if (!stewardshipTotal.equals(active)
                || !applicabilityTotal.add(noVersion).add(unreadable).equals(active)) {
            throw HealthFailure.unavailable();
        }

        BigInteger evaluable = expired.add(expiring).add(effective);
        KnowledgeHealthInsightsVo.CoverageGrade coverage = active.signum() == 0 ? null : coverage(evaluable, active);
        if (active.signum() == 0 && evaluable.signum() != 0) {
            throw HealthFailure.unavailable();
        }
        if (active.signum() > 0 && evaluable.compareTo(active) > 0) {
            throw HealthFailure.unavailable();
        }

        var dimensionScores = new ArrayList<BigDecimal>(2);
        if (active.signum() > 0) {
            BigDecimal maintenancePoints = new BigDecimal(stewardshipOk)
                    .add(new BigDecimal(dueSoon).multiply(new BigDecimal("0.5")));
            dimensionScores.add(score(maintenancePoints, active));
        }
        if (evaluable.signum() > 0) {
            BigDecimal applicabilityPoints = new BigDecimal(effective)
                    .add(new BigDecimal(expiring).multiply(new BigDecimal("0.5")));
            dimensionScores.add(score(applicabilityPoints, evaluable));
        }

        if (dimensionScores.isEmpty()) {
            return new KnowledgeHealthInsightsVo.Score(
                    KnowledgeHealthInsightsVo.ScoreStatus.NO_EVALUABLE_SIGNAL, null, coverage,
                    "没有可评估的维护或适用期信号；评分不代表资料正文正确性。"
            );
        }
        BigDecimal total = dimensionScores.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(dimensionScores.size()), 1, RoundingMode.HALF_UP);
        return new KnowledgeHealthInsightsVo.Score(
                KnowledgeHealthInsightsVo.ScoreStatus.AVAILABLE, total, coverage,
                evaluable.signum() == 0
                        ? "评分仅按维护维度计算；当前没有纳入适用期维度，评分不代表资料正文正确性。"
                        : "维护与适用期维度分别求均分后等权平均；评分不代表资料正文正确性。"
        );
    }

    public static List<KnowledgeHealthInsightsVo.Topic> topics(List<HealthInsightsRows.TopicAggregate> rows) {
        if (rows == null) {
            throw HealthFailure.unavailable();
        }
        var result = new ArrayList<KnowledgeHealthInsightsVo.Topic>();
        Set<Long> seen = new HashSet<>();
        BigInteger previousCount = null;
        for (HealthInsightsRows.TopicAggregate row : rows) {
            if (row == null || row.topicId() <= 0 || !seen.add(row.topicId()) || !canonicalName(row.name())) {
                throw HealthFailure.unavailable();
            }
            BigInteger questionCount = count(row.questionCount());
            BigInteger openCount = count(row.openQuestionCount());
            BigInteger reporterCount = count(row.distinctReporterCount());
            if (reporterCount.compareTo(THREE) < 0 || questionCount.signum() == 0
                    || reporterCount.compareTo(questionCount) > 0 || openCount.compareTo(questionCount) > 0
                    || previousCount != null && questionCount.compareTo(previousCount) > 0) {
                throw HealthFailure.unavailable();
            }
            previousCount = questionCount;
            result.add(new KnowledgeHealthInsightsVo.Topic(Long.toString(row.topicId()), row.name(), row.enabled(),
                    questionCount.toString(), openCount.toString()));
        }
        return List.copyOf(result);
    }

    public static String revision(Long revision) {
        if (revision == null || revision < 0) {
            throw HealthFailure.unavailable();
        }
        return revision.toString();
    }

    private static BigDecimal score(BigDecimal points, BigInteger count) {
        if (count.signum() <= 0 || points.signum() < 0 || points.compareTo(new BigDecimal(count)) > 0) {
            throw HealthFailure.unavailable();
        }
        return points.multiply(HUNDRED).divide(new BigDecimal(count), 1, RoundingMode.HALF_UP);
    }

    private static KnowledgeHealthInsightsVo.CoverageGrade coverage(BigInteger evaluable, BigInteger active) {
        BigInteger percentageTimesDenominator = evaluable.multiply(HUNDRED.toBigInteger());
        if (percentageTimesDenominator.compareTo(active.multiply(EIGHTY)) >= 0) {
            return KnowledgeHealthInsightsVo.CoverageGrade.BROAD;
        }
        if (percentageTimesDenominator.compareTo(active.multiply(FIFTY)) >= 0) {
            return KnowledgeHealthInsightsVo.CoverageGrade.PARTIAL;
        }
        return KnowledgeHealthInsightsVo.CoverageGrade.LIMITED;
    }

    private static BigInteger count(String value) {
        return HealthProjection.number(value);
    }

    private static boolean canonicalName(String value) {
        try {
            return KnowledgeGapTopicInputs.normalizeName(value).equals(value);
        } catch (RuntimeException invalid) {
            return false;
        }
    }
}
