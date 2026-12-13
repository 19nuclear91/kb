package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.domain.dto.health.HealthInsightsRows;
import com.zhishiku.kb.app.domain.dto.health.HealthInsightsSelection;
import com.zhishiku.kb.app.mapper.health.HealthInsightsMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 仅用进程内问题元数据验证洞察聚合语义；样例没有正文、标签或文档内容。 */
class HealthInsightsTopicAggregationTest {
    private static final long SPACE_ID = 9L;
    private static final LocalDate THROUGH = LocalDate.of(2026, 12, 12);
    private static final LocalDate FROM = THROUGH.minusDays(89);
    private static final OffsetDateTime AT_START = FROM.atStartOfDay(ZoneId.of("Asia/Shanghai")).toOffsetDateTime();
    private static final OffsetDateTime AT_END = THROUGH.atTime(23, 59, 59)
            .atZone(ZoneId.of("Asia/Shanghai")).toOffsetDateTime();

    @Test
    void windowIsInclusiveNinetyLocalDaysAndWithdrawnUnclassifiedOrUndersizedTopicsAreOmitted() {
        var mapper = new MemoryTopicFacts();
        mapper.add(1, 11, 101L, "SUBMITTED", AT_START);
        mapper.add(2, 12, 101L, "CLOSED", AT_START);
        mapper.add(3, 11, 101L, "IN_PROGRESS", AT_END);
        mapper.add(4, 13, 101L, "AWAITING_CONFIRMATION", AT_END);
        mapper.add(5, 14, 101L, "WITHDRAWN", AT_END);
        mapper.add(6, 15, 101L, "RESOLVED", AT_START.minusDays(1));
        mapper.add(7, 16, 101L, "CLOSED", AT_END.plusDays(1));
        mapper.add(8, 17, 101L, "CLOSED", AT_END, 10L);
        mapper.add(9, 18, 102L, "SUBMITTED", AT_END);
        mapper.add(10, 19, 102L, "RESOLVED", AT_END);
        mapper.add(11, 20, 103L, "SUBMITTED", AT_END);
        mapper.add(12, 21, null, "SUBMITTED", AT_END);

        var result = mapper.topicAggregates(selection());

        assertThat(result).containsExactly(new HealthInsightsRows.TopicAggregate(101L, "主题A", false,
                "4", "3", "3"));
        assertThat(result.toString()).doesNotContain("101", "11", "12", "13", "描述", "正文");
    }

    @Test
    void aggregateUsesOnlyCurrentTopicAssignmentAfterReclassification() {
        var mapper = new MemoryTopicFacts();
        mapper.add(1, 11, 201L, "SUBMITTED", AT_END);
        mapper.add(2, 12, 201L, "CLOSED", AT_END);
        mapper.add(3, 13, 202L, "IN_PROGRESS", AT_END);
        mapper.add(4, 21, 202L, "SUBMITTED", AT_END);
        mapper.add(5, 22, 202L, "RESOLVED", AT_END);

        var result = mapper.topicAggregates(selection());

        assertThat(result).containsExactly(new HealthInsightsRows.TopicAggregate(202L, "主题B", true,
                "3", "2", "3"));
    }

    private static HealthInsightsSelection selection() {
        return new HealthInsightsSelection(SPACE_ID, THROUGH, FROM, THROUGH, "Asia/Shanghai",
                List.of(SPACE_ID), List.of("1:7"), (short) 2);
    }

    private record GapFact(long gapId, long spaceId, long reporterId, Long topicId, String state,
                           OffsetDateTime createdAt) {
    }

    private record TopicFact(long topicId, String name, boolean enabled) {
    }

    private static final class MemoryTopicFacts implements HealthInsightsMapper {
        private final List<GapFact> gaps = new ArrayList<>();
        private final Map<Long, TopicFact> topics = new HashMap<>();

        private MemoryTopicFacts() {
            topics.put(101L, new TopicFact(101L, "主题A", false));
            topics.put(201L, new TopicFact(201L, "旧主题", true));
            topics.put(202L, new TopicFact(202L, "主题B", true));
        }

        private void add(long gapId, long reporterId, Long topicId, String state, OffsetDateTime createdAt) {
            add(gapId, reporterId, topicId, state, createdAt, SPACE_ID);
        }

        private void add(long gapId, long reporterId, Long topicId, String state, OffsetDateTime createdAt, long spaceId) {
            gaps.add(new GapFact(gapId, spaceId, reporterId, topicId, state, createdAt));
        }

        @Override
        public HealthInsightsRows.ScoreFacts scoreFacts(HealthInsightsSelection selection) {
            throw new UnsupportedOperationException("This in-memory fixture only aggregates topics");
        }

        @Override
        public List<HealthInsightsRows.TopicAggregate> topicAggregates(HealthInsightsSelection selection) {
            var grouped = new HashMap<Long, List<GapFact>>();
            for (GapFact gap : gaps) {
                LocalDate createdDate = gap.createdAt().atZoneSameInstant(ZoneId.of(selection.businessTimeZone())).toLocalDate();
                if (gap.spaceId() == selection.spaceId() && gap.topicId() != null && !gap.state().equals("WITHDRAWN")
                        && !createdDate.isBefore(selection.fromDate()) && !createdDate.isAfter(selection.throughDate())) {
                    grouped.computeIfAbsent(gap.topicId(), ignored -> new ArrayList<>()).add(gap);
                }
            }
            var rows = new ArrayList<HealthInsightsRows.TopicAggregate>();
            for (Map.Entry<Long, List<GapFact>> entry : grouped.entrySet()) {
                Set<Long> reporters = entry.getValue().stream().map(GapFact::reporterId).collect(java.util.stream.Collectors.toSet());
                if (reporters.size() < 3) {
                    continue;
                }
                TopicFact topic = topics.get(entry.getKey());
                long open = entry.getValue().stream().filter(gap -> !Set.of("RESOLVED", "CLOSED", "WITHDRAWN").contains(gap.state())).count();
                rows.add(new HealthInsightsRows.TopicAggregate(topic.topicId(), topic.name(), topic.enabled(),
                        Integer.toString(entry.getValue().size()), Long.toString(open), Integer.toString(reporters.size())));
            }
            return rows.stream().sorted(java.util.Comparator.comparingLong(
                    (HealthInsightsRows.TopicAggregate row) -> Long.parseLong(row.questionCount())).reversed()
                    .thenComparingLong(HealthInsightsRows.TopicAggregate::topicId)).toList();
        }
    }
}
