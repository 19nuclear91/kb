package com.zhishiku.kb.ai.model;

import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictFindingType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ConflictValueNormalizerTest {
    @Test
    void amountNormalizationSupportsExplicitRmbUnitsAndFullWidthDigits() {
        assertResult(ConflictFindingType.AMOUNT, "5,000元", "０．５万元", "元", "万元", null, null,
                List.of(), ConflictValueNormalizer.Status.EQUIVALENT, "5000", "5000");
        assertResult(ConflictFindingType.AMOUNT, "¥5,000", "人民币5000元", "¥", "元", null, null,
                List.of(), ConflictValueNormalizer.Status.EQUIVALENT, "5000", "5000");
        assertResult(ConflictFindingType.AMOUNT, "50,00元", "5000元", "元", "元", null, null,
                List.of(), ConflictValueNormalizer.Status.NEEDS_REVIEW, null, null);
        assertResult(ConflictFindingType.AMOUNT, "500", "500元", null, "元", null, null,
                List.of(), ConflictValueNormalizer.Status.NEEDS_REVIEW, null, null);
    }

    @Test
    void ratiosQuantitiesAndComparatorsKeepDifferentUnitsAndDirectionsDistinct() {
        assertResult(ConflictFindingType.RATIO, "２０％", "20%", "％", "%", null, null,
                List.of(), ConflictValueNormalizer.Status.EQUIVALENT, "20", "20");
        assertResult(ConflictFindingType.RATIO, "5%", "5个百分点", "%", "百分点", null, null,
                List.of(), ConflictValueNormalizer.Status.NEEDS_REVIEW, null, null);
        assertResult(ConflictFindingType.QUANTITY, "5人", "5名", "人", "名", null, null,
                List.of(), ConflictValueNormalizer.Status.NEEDS_REVIEW, null, null);
        assertResult(ConflictFindingType.QUANTITY, "５人", "5人", "人", "人", null, null,
                List.of(), ConflictValueNormalizer.Status.EQUIVALENT, "5", "5");
        assertResult(ConflictFindingType.AMOUNT, "不支持500元", "500元", "元", "元", "不支持", "不支持",
                List.of(), ConflictValueNormalizer.Status.NEEDS_REVIEW, null, null);
        assertResult(ConflictFindingType.AMOUNT, "500元", "500元", "元", "元", "不超过", "至少",
                List.of(), ConflictValueNormalizer.Status.DIFFERENT, "500", "500");
    }

    @Test
    void datesRequireCompleteValidCalendarValuesAndNormalizeSupportedFormats() {
        assertResult(ConflictFindingType.DATE, "２０２６/１/２", "2026年1月2日", null, null, null, null,
                List.of(), ConflictValueNormalizer.Status.NEEDS_REVIEW, null, null);
        assertResult(ConflictFindingType.DATE, "２０２６/０１/０２", "2026年1月2日", null, null, null, null,
                List.of(), ConflictValueNormalizer.Status.EQUIVALENT, "2026-01-02", "2026-01-02");
        assertResult(ConflictFindingType.DATE, "2026-02-30", "2026-03-02", null, null, null, null,
                List.of(), ConflictValueNormalizer.Status.NEEDS_REVIEW, null, null);
        assertResult(ConflictFindingType.DATE, "1月2日", "2026-01-02", null, null, null, null,
                List.of(), ConflictValueNormalizer.Status.NEEDS_REVIEW, null, null);
        assertResult(ConflictFindingType.DATE, "2026-01-02", "2026/01/02", null, null, null, null,
                List.of(), ConflictValueNormalizer.Status.EQUIVALENT, "2026-01-02", "2026-01-02");
    }

    @Test
    void deadlinesRequireTheSameExplicitUnitAndPreciselyMatchingStartEvent() {
        assertResult(ConflictFindingType.DEADLINE, "５个工作日", "5工作日", "工作日", "工作日", null, null,
                List.of("MAIN：自材料提交之日起", "REFERENCE：自材料提交之日起"),
                ConflictValueNormalizer.Status.EQUIVALENT, "5", "5");
        assertResult(ConflictFindingType.DEADLINE, "5天", "5自然日", "天", "自然日", null, null,
                List.of("MAIN：自提交之日起", "REFERENCE：自提交之日起"),
                ConflictValueNormalizer.Status.NEEDS_REVIEW, null, null);
        assertResult(ConflictFindingType.DEADLINE, "5个工作日", "7个工作日", "工作日", "工作日", null, null,
                List.of("MAIN：自申请之日起", "REFERENCE：自审批之日起"),
                ConflictValueNormalizer.Status.NEEDS_REVIEW, null, null);
        assertResult(ConflictFindingType.DEADLINE, "5个工作日", "7个工作日", "工作日", "工作日", null, null,
                List.of("MAIN：地区A", "REFERENCE：地区A"),
                ConflictValueNormalizer.Status.NEEDS_REVIEW, null, null);
        assertResult(ConflictFindingType.DEADLINE, "5个工作日", "7个工作日", "工作日", "工作日", null, null,
                List.of("MAIN：起算点：提交完成", "REFERENCE：起算点：提交完成"),
                ConflictValueNormalizer.Status.DIFFERENT, "5", "7");
    }

    private static void assertResult(ConflictFindingType type, String main, String reference,
                                    String mainUnit, String referenceUnit,
                                    String mainComparator, String referenceComparator,
                                    List<String> conditions, ConflictValueNormalizer.Status expectedStatus,
                                    String expectedMain, String expectedReference) {
        var finding = new ConflictProtocol.Finding(type, "事项", "主文表述", "参考表述", main, reference,
                mainUnit, referenceUnit, mainComparator, referenceComparator, conditions, "待复核理由",
                List.of("核对适用条件"), deadlineEvidence(type, conditions));

        var result = ConflictValueNormalizer.compare(finding);

        assertThat(result.status()).isEqualTo(expectedStatus);
        assertThat(result.mainCanonicalValue()).isEqualTo(expectedMain);
        assertThat(result.referenceCanonicalValue()).isEqualTo(expectedReference);
    }

    private static List<ConflictProtocol.Evidence> deadlineEvidence(ConflictFindingType type, List<String> conditions) {
        if (type != ConflictFindingType.DEADLINE) {
            return List.of();
        }
        String mainQuote = conditions.stream().filter(value -> value.startsWith("MAIN："))
                .map(value -> value.substring("MAIN：".length())).findFirst().orElse("");
        String referenceQuote = conditions.stream().filter(value -> value.startsWith("REFERENCE："))
                .map(value -> value.substring("REFERENCE：".length())).findFirst().orElse("");
        return List.of(evidence("MAIN", mainQuote), evidence("REFERENCE", referenceQuote));
    }

    private static ConflictProtocol.Evidence evidence(String side, String quote) {
        return new ConflictProtocol.Evidence(com.zhishiku.kb.common.enums.conflict.ConflictSourceRole.valueOf(side),
                0, com.zhishiku.kb.common.enums.conflict.ConflictEvidenceField.BODY, null, null, 0,
                quote.codePointCount(0, quote.length()), quote);
    }
}
