package com.zhishiku.kb.app.service.impl.topic;

import com.zhishiku.kb.app.conversation.model.ConversationRow;
import com.zhishiku.kb.app.domain.topic.TopicMemberRow;
import com.zhishiku.kb.app.domain.topic.TopicRow;
import com.zhishiku.kb.app.mapper.topic.TopicMapper;
import com.zhishiku.kb.app.service.topic.TopicFailure;
import com.zhishiku.kb.common.domain.dto.topic.TopicScope;
import com.zhishiku.kb.common.enums.topic.ConversationKind;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StoredTopicScopeServiceTest {
    private final TopicMapper mapper = mock(TopicMapper.class);
    private final StoredTopicScopeService service = new StoredTopicScopeService(mapper);

    @Test
    void restoresExactSelectionAndKeepsHardLimitIndependentOfCreationSettings() {
        var scope = new TopicScope(TopicScopeType.SPACES, List.of(Long.MAX_VALUE, 2L, 3L, 4L, 5L));
        when(mapper.find(9)).thenReturn(new TopicRow(9, scope.type(), 5, scope.digest()));
        when(mapper.members(9)).thenReturn(List.of(new TopicMemberRow(9, 0, Long.MAX_VALUE),
                new TopicMemberRow(9, 1, 2), new TopicMemberRow(9, 2, 3), new TopicMemberRow(9, 3, 4),
                new TopicMemberRow(9, 4, 5)));
        assertThat(service.load(conversation())).isEqualTo(scope);
    }

    @Test
    void missingCorruptAndPartialRangesAreUnavailableRatherThanEmpty() {
        var scope = new TopicScope(TopicScopeType.DOCUMENTS, List.of(11L, 12L));
        var row = new TopicRow(9, scope.type(), 2, scope.digest());
        assertUnavailable();
        when(mapper.find(9)).thenReturn(row);
        for (var broken : List.of(List.<TopicMemberRow>of(), List.of(new TopicMemberRow(9, 0, 11)),
                List.of(new TopicMemberRow(9, 1, 11), new TopicMemberRow(9, 0, 12)),
                List.of(new TopicMemberRow(8, 0, 11), new TopicMemberRow(9, 1, 12)),
                List.of(new TopicMemberRow(9, 0, 12), new TopicMemberRow(9, 1, 11)),
                List.of(new TopicMemberRow(9, 0, 11), new TopicMemberRow(9, 1, 11)))) {
            when(mapper.members(9)).thenReturn(broken);
            assertUnavailable();
        }
        when(mapper.members(9)).thenThrow(new IllegalStateException("private diagnostic"));
        assertUnavailable();
    }

    @Test
    void normalConversationsAndTombstonesHaveNoReadableScope() {
        var row = conversation();
        row.setKind(ConversationKind.CHAT);
        assertThatThrownBy(() -> service.load(row)).isInstanceOfSatisfying(TopicFailure.class,
                error -> assertThat(error.httpStatus()).isEqualTo(404));
        row.setKind(ConversationKind.TOPIC);
        row.setDeletedAt(Instant.EPOCH);
        assertThatThrownBy(() -> service.load(row)).isInstanceOfSatisfying(TopicFailure.class,
                error -> assertThat(error.httpStatus()).isEqualTo(404));
    }

    private void assertUnavailable() {
        assertThatThrownBy(() -> service.load(conversation())).isInstanceOfSatisfying(TopicFailure.class,
                error -> {
                    assertThat(error.httpStatus()).isEqualTo(503);
                    assertThat(error.getMessage()).doesNotContain("private");
                });
    }

    private ConversationRow conversation() {
        var row = new ConversationRow();
        row.setId(9L);
        row.setKind(ConversationKind.TOPIC);
        return row;
    }
}
