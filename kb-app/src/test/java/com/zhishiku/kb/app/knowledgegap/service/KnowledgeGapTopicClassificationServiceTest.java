package com.zhishiku.kb.app.knowledgegap.service;

import com.zhishiku.kb.app.auth.service.IdentityQueryService;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.knowledgegap.mapper.KnowledgeGapMapper;
import com.zhishiku.kb.app.knowledgegap.mapper.KnowledgeGapTopicMapper;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapCategory;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapRows;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapSource;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapState;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicInputs;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicRows;
import com.zhishiku.kb.common.api.ApiException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KnowledgeGapTopicClassificationServiceTest {
    private static final long ACTOR = 41L;
    private static final long GAP_ID = 11L;
    private static final long TOPIC_ID = 7L;
    private static final String REQUEST_ID = "classification-one";
    private static final Instant NOW = Instant.parse("2026-12-12T00:00:00Z");

    @Test
    void classificationAdvancesOnlyTopicRevisionAndAppendsIdentityOnlyHistory() {
        Fixture fixture = fixture(KnowledgeGapState.IN_PROGRESS, null, 0);
        when(fixture.topics.lock(TOPIC_ID)).thenReturn(topic(TOPIC_ID, "主题甲", true));
        when(fixture.gaps.updateTopicClassification(GAP_ID, 0, TOPIC_ID, 1)).thenReturn(1);
        when(fixture.topics.insertHistory(any())).thenReturn(1);
        when(fixture.topics.insertClassificationCommand(any())).thenReturn(1);

        var receipt = fixture.service.classify(GAP_ID, new KnowledgeGapTopicInputs.Classification(TOPIC_ID, 0), REQUEST_ID);

        assertThat(receipt.gapId()).isEqualTo(GAP_ID);
        assertThat(receipt.topicId()).isEqualTo(TOPIC_ID);
        assertThat(receipt.topicRevision()).isEqualTo(1);
        assertThat(receipt.changed()).isTrue();
        assertThat(receipt.replayed()).isFalse();
        var history = org.mockito.ArgumentCaptor.forClass(KnowledgeGapTopicRows.History.class);
        verify(fixture.topics).insertHistory(history.capture());
        assertThat(history.getValue().fromTopicId()).isNull();
        assertThat(history.getValue().toTopicId()).isEqualTo(TOPIC_ID);
        assertThat(history.getValue().actorUserId()).isEqualTo(ACTOR);
        assertThat(history.getValue().occurredAt()).isNull();
        verify(fixture.gaps).updateTopicClassification(GAP_ID, 0, TOPIC_ID, 1);
        verify(fixture.gaps, never()).advance(anyLong(), anyLong(), anyLong(), any());
        verify(fixture.gaps, never()).insertEvent(any());
        verify(fixture.gaps, never()).insertEntry(any());
    }

    @Test
    void aMatchingRetryReturnsItsOriginalReceiptWithoutAnotherRevisionOrHistory() {
        Fixture fixture = fixture(KnowledgeGapState.IN_PROGRESS, null, 0);
        when(fixture.topics.lock(TOPIC_ID)).thenReturn(topic(TOPIC_ID, "主题甲", true));
        when(fixture.gaps.updateTopicClassification(GAP_ID, 0, TOPIC_ID, 1)).thenReturn(1);
        when(fixture.topics.insertHistory(any())).thenReturn(1);
        when(fixture.topics.insertClassificationCommand(any())).thenReturn(1);
        fixture.service.classify(GAP_ID, new KnowledgeGapTopicInputs.Classification(TOPIC_ID, 0), REQUEST_ID);
        var command = org.mockito.ArgumentCaptor.forClass(KnowledgeGapTopicRows.ClassificationCommand.class);
        verify(fixture.topics).insertClassificationCommand(command.capture());
        when(fixture.topics.classificationCommand(REQUEST_ID)).thenReturn(command.getValue());
        when(fixture.topics.assignment(GAP_ID)).thenReturn(
                new KnowledgeGapTopicRows.Assignment(GAP_ID, TOPIC_ID, 1, "主题甲", true));

        var replay = fixture.service.classify(GAP_ID,
                new KnowledgeGapTopicInputs.Classification(TOPIC_ID, 0), REQUEST_ID);

        assertThat(replay).isEqualTo(new com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicViews
                .ClassificationReceipt(GAP_ID, TOPIC_ID, 1, true, true));
        verify(fixture.gaps).updateTopicClassification(GAP_ID, 0, TOPIC_ID, 1);
        verify(fixture.topics).insertHistory(any());
        verify(fixture.topics).insertClassificationCommand(any());
    }

    @Test
    void terminalStateAndConcurrentRevisionChangeCannotWriteHistoryOrReceipt() {
        Fixture terminal = fixture(KnowledgeGapState.CLOSED, null, 0);
        assertConflict(() -> terminal.service.classify(GAP_ID,
                new KnowledgeGapTopicInputs.Classification(TOPIC_ID, 0), REQUEST_ID));
        verify(terminal.topics, never()).lock(TOPIC_ID);
        verify(terminal.topics, never()).insertHistory(any());
        verify(terminal.topics, never()).insertClassificationCommand(any());

        Fixture raced = fixture(KnowledgeGapState.IN_PROGRESS, null, 0);
        when(raced.topics.lock(TOPIC_ID)).thenReturn(topic(TOPIC_ID, "主题甲", true));
        when(raced.gaps.updateTopicClassification(GAP_ID, 0, TOPIC_ID, 1)).thenReturn(0);

        assertConflict(() -> raced.service.classify(GAP_ID,
                new KnowledgeGapTopicInputs.Classification(TOPIC_ID, 0), "concurrent-classification"));

        verify(raced.topics, never()).insertHistory(any());
        verify(raced.topics, never()).insertClassificationCommand(any());
    }

    @Test
    void unchangedClassificationCreatesReceiptWithoutInventingHistory() {
        Fixture fixture = fixture(KnowledgeGapState.SUBMITTED, TOPIC_ID, 5);
        when(fixture.topics.lock(TOPIC_ID)).thenReturn(topic(TOPIC_ID, "主题甲", true));
        when(fixture.topics.insertClassificationCommand(any())).thenReturn(1);

        var receipt = fixture.service.classify(GAP_ID,
                new KnowledgeGapTopicInputs.Classification(TOPIC_ID, 5), REQUEST_ID);

        assertThat(receipt.changed()).isFalse();
        assertThat(receipt.topicRevision()).isEqualTo(5);
        verify(fixture.gaps, never()).updateTopicClassification(anyLong(), anyLong(), any(), anyLong());
        verify(fixture.topics, never()).insertHistory(any());
        verify(fixture.topics).insertClassificationCommand(any());
    }

    @Test
    void historyReturnsCurrentTopicAndOnlyTheBoundedIdentityFacts() {
        Fixture fixture = fixture(KnowledgeGapState.IN_PROGRESS, TOPIC_ID, 1);
        when(fixture.topics.assignment(GAP_ID)).thenReturn(
                new KnowledgeGapTopicRows.Assignment(GAP_ID, TOPIC_ID, 1, "主题甲", true));
        when(fixture.topics.history(eq(GAP_ID), isNull(), eq(21))).thenReturn(List.of(
                new KnowledgeGapTopicRows.History(GAP_ID, 1, null, null, null, TOPIC_ID, "主题甲", true,
                        ACTOR, NOW)));
        when(fixture.identities.labels(anyCollection())).thenReturn(Map.of(ACTOR, "受理员"));

        var page = fixture.service.history(Long.toString(GAP_ID), Map.of());

        assertThat(page.currentTopic().topicId()).isEqualTo(TOPIC_ID);
        assertThat(page.topicRevision()).isEqualTo(1);
        assertThat(page.hasMore()).isFalse();
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().fromTopic()).isNull();
        assertThat(page.items().getFirst().toTopic().name()).isEqualTo("主题甲");
        assertThat(page.items().getFirst().actor().label()).isEqualTo("受理员");
        assertThat(page.items().getFirst().occurredAt()).isEqualTo(NOW);
    }

    private static Fixture fixture(KnowledgeGapState state, Long topicId, long topicRevision) {
        var access = mock(KnowledgeGapAccess.class);
        var gaps = mock(KnowledgeGapMapper.class);
        var topics = mock(KnowledgeGapTopicMapper.class);
        var identities = mock(IdentityQueryService.class);
        var actor = mock(PermissionService.PrincipalHandle.class);
        when(actor.userId()).thenReturn(ACTOR);
        when(access.current()).thenReturn(actor);
        KnowledgeGapRows.Gap visible = gap(state);
        when(access.requireVisible(actor, GAP_ID)).thenReturn(visible);
        when(gaps.lock(GAP_ID, ACTOR)).thenReturn(visible);
        when(topics.lockClassificationRequest(any())).thenReturn(1);
        when(topics.assignment(GAP_ID)).thenReturn(new KnowledgeGapTopicRows.Assignment(GAP_ID, topicId,
                topicRevision, topicId == null ? null : "主题甲", topicId == null ? null : true));
        when(topics.classificationCommand(any())).thenReturn(null);
        return new Fixture(new KnowledgeGapTopicClassificationService(access, gaps, topics, identities), gaps,
                topics, identities);
    }

    private static KnowledgeGapRows.Gap gap(KnowledgeGapState state) {
        return new KnowledgeGapRows.Gap(GAP_ID, 8, KnowledgeGapCategory.OTHER, KnowledgeGapSource.MANUAL,
                "不参与分类投影的描述", "GAP_SHARE_V1", state, 12, 9L, 3, null, null, NOW, NOW);
    }

    private static KnowledgeGapTopicRows.Topic topic(long id, String name, boolean enabled) {
        return new KnowledgeGapTopicRows.Topic(id, name, enabled, 0, ACTOR, NOW, NOW);
    }

    private static void assertConflict(ThrowingCallable operation) {
        assertThatThrownBy(operation).isInstanceOf(ApiException.class)
                .hasFieldOrPropertyWithValue("httpStatus", 409);
    }

    private static final class Fixture {
        private final KnowledgeGapTopicClassificationService service;
        private final KnowledgeGapMapper gaps;
        private final KnowledgeGapTopicMapper topics;
        private final IdentityQueryService identities;

        private Fixture(KnowledgeGapTopicClassificationService service, KnowledgeGapMapper gaps,
                        KnowledgeGapTopicMapper topics, IdentityQueryService identities) {
            this.service = service;
            this.gaps = gaps;
            this.topics = topics;
            this.identities = identities;
        }
    }
}
