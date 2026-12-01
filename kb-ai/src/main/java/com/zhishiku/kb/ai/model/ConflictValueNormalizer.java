package com.zhishiku.kb.ai.model;

import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictFindingType;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 仅规范化 D-13 支持目录内的明确表达，不推断币种、单位或适用口径。 */
public final class ConflictValueNormalizer {
    private static final String NUMBER = "([+-]?(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.[0-9]+)?)";
    private static final Pattern AMOUNT = Pattern.compile("^(人民币|RMB|[¥￥])?\\s*" + NUMBER
            + "\\s*(亿元|万元|元)?\\s*(人民币|RMB|[¥￥])?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern RATIO = Pattern.compile("^" + NUMBER + "\\s*([%％])?$");
    private static final Pattern QUANTITY = Pattern.compile("^([0-9]+)\\s*(?:个)?\\s*(个|件|份|人|名|次|间|张)$");
    private static final Pattern DEADLINE = Pattern.compile("^" + NUMBER
            + "\\s*(?:个)?\\s*(小时|天|自然日|工作日|周|月)$");
    private static final Pattern DATE = Pattern.compile("^([0-9]{4})([-/])([0-9]{2})\\2([0-9]{2})$");
    private static final Pattern CHINESE_DATE = Pattern.compile("^([0-9]{4})年([0-9]{1,2})月([0-9]{1,2})日$");
    private static final Pattern START_EVENT = Pattern.compile("(?:自|从)([^，,；;]{1,80}?(?:之日起|次日起|起算|起))");
    private static final Pattern START_LABEL = Pattern.compile("^起算点\\s*[:：=＝]\\s*(.{1,80})$");
    private static final Pattern SIDE_CONDITION = Pattern.compile("^(MAIN|REFERENCE)\\s*[:：]\\s*(.*)$");

    private ConflictValueNormalizer() {
    }

    public static Comparison compare(ConflictProtocol.Finding finding) {
        if (finding == null || finding.type() == null) {
            return review("UNSUPPORTED_VALUE");
        }
        try {
            if (finding.type() == ConflictFindingType.DATE) {
                return compareDates(finding);
            }
            Normalized main = normalize(finding.type(), finding.mainRawValue(), finding.mainUnit());
            Normalized reference = normalize(finding.type(), finding.referenceRawValue(), finding.referenceUnit());
            if (main == null || reference == null) {
                return review("UNSUPPORTED_VALUE");
            }
            if (!main.unit().equals(reference.unit())) {
                return review("UNIT_MISMATCH");
            }
            if (finding.type() == ConflictFindingType.DEADLINE) {
                String mainStart = startEvent(finding.conditions(), finding.evidence(), "MAIN");
                String referenceStart = startEvent(finding.conditions(), finding.evidence(), "REFERENCE");
                if (mainStart == null || referenceStart == null) {
                    return review("DEADLINE_START_MISSING");
                }
                if (!mainStart.equals(referenceStart)) {
                    return review("DEADLINE_START_MISMATCH");
                }
            }
            String comparatorDifference = compareComparators(finding.mainComparator(), finding.referenceComparator());
            if (comparatorDifference != null && !"COMPARATOR_MISMATCH".equals(comparatorDifference)) {
                return review(comparatorDifference);
            }
            String mainValue = main.value().stripTrailingZeros().toPlainString();
            String referenceValue = reference.value().stripTrailingZeros().toPlainString();
            if ("COMPARATOR_MISMATCH".equals(comparatorDifference)) {
                return new Comparison(Status.DIFFERENT, mainValue, referenceValue, comparatorDifference);
            }
            if (main.value().compareTo(reference.value()) == 0
                    && sameComparator(finding.mainComparator(), finding.referenceComparator())) {
                return new Comparison(Status.EQUIVALENT, mainValue, referenceValue, "EQUIVALENT_VALUE");
            }
            return new Comparison(Status.DIFFERENT, mainValue, referenceValue, "DIFFERENT_VALUE");
        } catch (RuntimeException invalid) {
            return review("UNSUPPORTED_VALUE");
        }
    }

    private static Comparison compareDates(ConflictProtocol.Finding finding) {
        if (strip(finding.mainUnit()) != null || strip(finding.referenceUnit()) != null) {
            return review("UNIT_MISMATCH");
        }
        LocalDate main = date(finding.mainRawValue());
        LocalDate reference = date(finding.referenceRawValue());
        if (main == null || reference == null) {
            return review("UNSUPPORTED_VALUE");
        }
        String comparatorDifference = compareComparators(finding.mainComparator(), finding.referenceComparator());
        if (comparatorDifference != null && !"COMPARATOR_MISMATCH".equals(comparatorDifference)) {
            return review(comparatorDifference);
        }
        String mainValue = main.toString();
        String referenceValue = reference.toString();
        if ("COMPARATOR_MISMATCH".equals(comparatorDifference)) {
            return new Comparison(Status.DIFFERENT, mainValue, referenceValue, comparatorDifference);
        }
        if (main.equals(reference) && sameComparator(finding.mainComparator(), finding.referenceComparator())) {
            return new Comparison(Status.EQUIVALENT, mainValue, referenceValue, "EQUIVALENT_VALUE");
        }
        return new Comparison(Status.DIFFERENT, mainValue, referenceValue, "DIFFERENT_VALUE");
    }

    private static Normalized normalize(ConflictFindingType type, String raw, String declaredUnit) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = normalizeDigits(raw.strip());
        return switch (type) {
            case AMOUNT -> amount(value, declaredUnit);
            case RATIO -> ratio(value, declaredUnit);
            case QUANTITY -> quantity(value, declaredUnit);
            case DEADLINE -> deadline(value, declaredUnit);
            case DATE -> null;
        };
    }

    private static Normalized amount(String raw, String declaredUnit) {
        Matcher matcher = AMOUNT.matcher(raw);
        if (!matcher.matches()) {
            return null;
        }
        String prefixCurrency = matcher.group(1);
        BigDecimal number = decimal(matcher.group(2));
        String rawUnit = matcher.group(3);
        String suffixCurrency = matcher.group(4);
        String declared = strip(declaredUnit);
        BigDecimal rawFactor = amountFactor(rawUnit);
        BigDecimal declaredFactor = amountFactor(declared);
        if (declared != null && declaredFactor == null && !currency(declared)) {
            return null;
        }
        boolean hasCurrency = currency(prefixCurrency) || currency(suffixCurrency) || currency(declared);
        if (rawFactor != null && declaredFactor != null && rawFactor.compareTo(declaredFactor) != 0) {
            return null;
        }
        BigDecimal factor = rawFactor != null ? rawFactor : declaredFactor;
        if (factor == null && hasCurrency) {
            factor = BigDecimal.ONE;
        }
        if (factor == null) {
            return null;
        }
        return new Normalized(number.multiply(factor), "CNY");
    }

    private static Normalized ratio(String raw, String declaredUnit) {
        Matcher matcher = RATIO.matcher(raw);
        if (!matcher.matches()) {
            return null;
        }
        String rawUnit = matcher.group(2);
        String declared = strip(declaredUnit);
        if ((rawUnit != null && !"%".equals(rawUnit) && !"％".equals(rawUnit))
                || (declared != null && !"%".equals(declared) && !"％".equals(declared))) {
            return null;
        }
        if (rawUnit == null && declared == null) {
            return null;
        }
        return new Normalized(decimal(matcher.group(1)), "PERCENT");
    }

    private static Normalized quantity(String raw, String declaredUnit) {
        Matcher matcher = QUANTITY.matcher(raw);
        if (!matcher.matches()) {
            return null;
        }
        String rawUnit = matcher.group(2);
        String declared = strip(declaredUnit);
        if (declared != null && !declared.equals(rawUnit)) {
            return null;
        }
        return new Normalized(new BigDecimal(matcher.group(1)), rawUnit);
    }

    private static Normalized deadline(String raw, String declaredUnit) {
        Matcher matcher = DEADLINE.matcher(raw);
        if (!matcher.matches()) {
            return null;
        }
        String rawUnit = matcher.group(2);
        String declared = strip(declaredUnit);
        if (declared != null && !declared.equals(rawUnit)) {
            return null;
        }
        return new Normalized(decimal(matcher.group(1)), rawUnit);
    }

    private static BigDecimal amountFactor(String unit) {
        if (unit == null) {
            return null;
        }
        return switch (unit) {
            case "元" -> BigDecimal.ONE;
            case "万元" -> BigDecimal.valueOf(10_000);
            case "亿元" -> BigDecimal.valueOf(100_000_000);
            default -> null;
        };
    }

    private static boolean currency(String value) {
        return value != null && ("人民币".equalsIgnoreCase(value) || "RMB".equalsIgnoreCase(value)
                || "¥".equals(value) || "￥".equals(value));
    }

    private static BigDecimal decimal(String value) {
        return new BigDecimal(value.replace(",", ""));
    }

    private static LocalDate date(String raw) {
        if (raw == null) {
            return null;
        }
        String value = normalizeDigits(raw.strip());
        Matcher matcher = DATE.matcher(value);
        if (matcher.matches()) {
            return localDate(matcher.group(1), matcher.group(3), matcher.group(4));
        }
        matcher = CHINESE_DATE.matcher(value);
        if (matcher.matches()) {
            return localDate(matcher.group(1), matcher.group(2), matcher.group(3));
        }
        return null;
    }

    private static LocalDate localDate(String year, String month, String day) {
        try {
            return LocalDate.of(Integer.parseInt(year), Integer.parseInt(month), Integer.parseInt(day));
        } catch (DateTimeException | NumberFormatException invalid) {
            return null;
        }
    }

    private static String compareComparators(String main, String reference) {
        Comparator left = comparator(main);
        Comparator right = comparator(reference);
        if (left == Comparator.UNSUPPORTED || right == Comparator.UNSUPPORTED) {
            return "COMPARATOR_UNSUPPORTED";
        }
        if ((left == null) != (right == null)) {
            return "COMPARATOR_MISSING";
        }
        if (left != null && left != right) {
            return "COMPARATOR_MISMATCH";
        }
        return null;
    }

    private static boolean sameComparator(String main, String reference) {
        return comparator(main) == comparator(reference);
    }

    private static Comparator comparator(String value) {
        String text = strip(value);
        if (text == null || text.isEmpty()) {
            return null;
        }
        return switch (text) {
            case "不超过", "最多", "至多", "不高于", "小于等于", "≤", "<=" -> Comparator.LE;
            case "至少", "不少于", "不低于", "大于等于", "≥", ">=" -> Comparator.GE;
            case "小于", "低于", "少于", "<" -> Comparator.LT;
            case "大于", "超过", "多于", ">" -> Comparator.GT;
            case "等于", "为", "固定为", "=" -> Comparator.EQ;
            default -> Comparator.UNSUPPORTED;
        };
    }

    private static String startEvent(List<String> conditions, List<ConflictProtocol.Evidence> evidence, String side) {
        if (conditions == null || evidence == null) {
            return null;
        }
        for (String condition : conditions) {
            Matcher labeled = SIDE_CONDITION.matcher(condition);
            if (!labeled.matches() || !side.equals(labeled.group(1))) {
                continue;
            }
            String value = labeled.group(2).strip();
            Matcher explicit = START_LABEL.matcher(value);
            if (explicit.matches()) {
                String start = explicit.group(1).strip();
                if (hasSupportingEvidence(evidence, side, start)) {
                    return start;
                }
            }
            Matcher event = START_EVENT.matcher(value);
            if (event.find()) {
                String start = event.group(1).strip();
                if (hasSupportingEvidence(evidence, side, start)) {
                    return start;
                }
            }
        }
        return null;
    }

    private static boolean hasSupportingEvidence(List<ConflictProtocol.Evidence> evidence, String side, String start) {
        return evidence.stream().anyMatch(item -> side.equals(item.side().name()) && item.quote().contains(start));
    }

    private static String normalizeDigits(String value) {
        StringBuilder normalized = new StringBuilder(value.length());
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (current >= '０' && current <= '９') {
                normalized.append((char) ('0' + current - '０'));
            } else if (current == '，') {
                normalized.append(',');
            } else if (current == '．') {
                normalized.append('.');
            } else if (current == '％') {
                normalized.append('%');
            } else {
                normalized.append(current);
            }
        }
        return normalized.toString();
    }

    private static String strip(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    private static Comparison review(String code) {
        return new Comparison(Status.NEEDS_REVIEW, null, null, code);
    }

    public enum Status {
        EQUIVALENT,
        DIFFERENT,
        NEEDS_REVIEW
    }

    /** 规范化值仅用于内部校验；字符串表示不会包含材料内容。 */
    public record Comparison(
            Status status,
            String mainCanonicalValue,
            String referenceCanonicalValue,
            String reasonCode
    ) {
        @Override
        public String toString() {
            return "ConflictValueComparison[status=" + status + ", reason=" + reasonCode + "]";
        }
    }

    private record Normalized(
            BigDecimal value,
            String unit
    ) {
    }

    private enum Comparator {
        LE,
        GE,
        LT,
        GT,
        EQ,
        UNSUPPORTED
    }
}
