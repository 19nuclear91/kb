package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.document.applicability.ValidityProperties;
import com.zhishiku.kb.app.document.applicability.mapper.BusinessClockMapper;
import com.zhishiku.kb.app.domain.dto.health.HealthInsightsRows;
import com.zhishiku.kb.app.domain.dto.health.HealthInsightsSelection;
import com.zhishiku.kb.app.knowledgegap.mapper.KnowledgeGapTopicMapper;
import com.zhishiku.kb.app.mapper.health.HealthInsightsMapper;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.common.security.PermissionScope;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class HealthInsightsReadServiceTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 12);
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-12T03:00:00Z");

    @Test
    void authorizationClockAndBothAggregatesShareOneBoundedSnapshot() {
        var access = mock(HealthAccess.class);
        var mapper = new MemoryInsightsMapper();
        var topics = mock(KnowledgeGapTopicMapper.class);
        var clock = mock(BusinessClockMapper.class);
        when(access.require(9)).thenReturn(PermissionScope.of(7, (short) 2, List.of(9L, 10L), Set.of("1:7")));
        when(clock.now()).thenReturn(NOW);
        when(topics.catalogRevision()).thenReturn(12L);
        mapper.scoreFacts = facts("4", "0", "0", "1", "1", "2", "0", "1", "2", "1", "0", "0", "0");
        mapper.topics = List.of(new HealthInsightsRows.TopicAggregate(31, "当前主题", true, "5", "3", "3"));
        var service = new HealthInsightsReadServiceImpl(access, mapper, topics, clock,
                new ValidityProperties("Asia/Shanghai"));

        var response = service.read(9);

        assertThat(response.definitionVersion()).isEqualTo("KNOWLEDGE_HEALTH_INSIGHTS_V1");
        assertThat(response.spaceId()).isEqualTo("9");
        assertThat(response.asOf()).isEqualTo(NOW);
        assertThat(response.asOfDate()).isEqualTo(TODAY);
        assertThat(response.topicWindow().fromDate()).isEqualTo(TODAY.minusDays(89));
        assertThat(response.topicWindow().throughDate()).isEqualTo(TODAY);
        assertThat(response.topicWindow().days()).isEqualTo(90);
        assertThat(response.topicCatalogRevision()).isEqualTo("12");
        assertThat(response.score().value()).isNotNull();
        assertThat(response.topics()).hasSize(1);
        assertThat(response.topics().getFirst().topicId()).isEqualTo("31");
        verify(clock).now();
        assertThat(mapper.selections).hasSize(2).allSatisfy(selection -> {
            assertThat(selection.spaceId()).isEqualTo(9);
            assertThat(selection.asOfDate()).isEqualTo(TODAY);
            assertThat(selection.fromDate()).isEqualTo(TODAY.minusDays(89));
            assertThat(selection.throughDate()).isEqualTo(TODAY);
            assertThat(selection.visibleSpaceIds()).containsExactly(9L, 10L);
            assertThat(selection.principalKeys()).containsExactly("1:7");
            assertThat(selection.clearanceLevel()).isEqualTo((short) 2);
        });
        assertThat(HealthBudget.current()).isNull();
    }

    @Test
    void noRadarAuthorizationDoesNotReadClockCatalogOrAggregateAndRepositoryFailureIsNotZero() {
        var access = mock(HealthAccess.class);
        var mapper = mock(HealthInsightsMapper.class);
        var topics = mock(KnowledgeGapTopicMapper.class);
        var clock = mock(BusinessClockMapper.class);
        when(access.require(9)).thenThrow(QueryException.forbidden());
        var service = new HealthInsightsReadServiceImpl(access, mapper, topics, clock,
                new ValidityProperties("Asia/Shanghai"));

        assertThatThrownBy(() -> service.read(9)).isInstanceOf(QueryException.class);
        verifyNoInteractions(clock, mapper, topics);

        doReturn(PermissionScope.of(7, (short) 2, List.of(9L), Set.of("1:7"))).when(access).require(9);
        when(clock.now()).thenReturn(NOW);
        when(topics.catalogRevision()).thenReturn(12L);
        when(mapper.scoreFacts(any())).thenThrow(new IllegalStateException("private query failure"));
        assertThatThrownBy(() -> service.read(9)).isInstanceOf(HealthFailure.class)
                .hasMessage("UNAVAILABLE").hasNoCause();
        verify(mapper, never()).topicAggregates(any());
        assertThat(HealthBudget.current()).isNull();
    }

    @Test
    void missingClockCatalogRevisionOrAggregateRowsCannotBecomeAnEmptySuccess() {
        var access = mock(HealthAccess.class);
        var mapper = new MemoryInsightsMapper();
        var topics = mock(KnowledgeGapTopicMapper.class);
        var clock = mock(BusinessClockMapper.class);
        when(access.require(9)).thenReturn(PermissionScope.of(7, (short) 2, List.of(9L), Set.of("1:7")));
        when(clock.now()).thenReturn(NOW);
        when(topics.catalogRevision()).thenReturn(null);
        var service = new HealthInsightsReadServiceImpl(access, mapper, topics, clock,
                new ValidityProperties("Asia/Shanghai"));

        assertThatThrownBy(() -> service.read(9)).isInstanceOf(HealthFailure.class);
        assertThat(mapper.selections).isEmpty();
        when(topics.catalogRevision()).thenReturn(0L);
        mapper.scoreFacts = facts("0", "0", "0", "0", "0", "0", "0", "0", "0", "0", "0", "0", "0");
        mapper.topics = null;
        assertThatThrownBy(() -> service.read(9)).isInstanceOf(HealthFailure.class);
        assertThat(mapper.selections).hasSize(2);
        assertThat(HealthBudget.current()).isNull();
    }

    private static HealthInsightsRows.ScoreFacts facts(String active, String unassigned, String needsReassign,
                                                       String overdue, String dueSoon, String ok, String expired,
                                                       String expiring, String effective, String undeclared,
                                                       String notYetEffective, String noVersion, String unreadable) {
        return new HealthInsightsRows.ScoreFacts(active, unassigned, needsReassign, overdue, dueSoon, ok,
                expired, expiring, effective, undeclared, notYetEffective, noVersion, unreadable);
    }

    private static final class MemoryInsightsMapper implements HealthInsightsMapper {
        private HealthInsightsRows.ScoreFacts scoreFacts;
        private List<HealthInsightsRows.TopicAggregate> topics;
        private final java.util.ArrayList<HealthInsightsSelection> selections = new java.util.ArrayList<>();

        @Override
        public HealthInsightsRows.ScoreFacts scoreFacts(HealthInsightsSelection selection) {
            selections.add(selection);
            return scoreFacts;
        }

        @Override
        public List<HealthInsightsRows.TopicAggregate> topicAggregates(HealthInsightsSelection selection) {
            selections.add(selection);
            return topics;
        }
    }
}
