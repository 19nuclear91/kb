package com.zhishiku.kb.common.domain.dto.topic;

import com.zhishiku.kb.common.conversation.RequestSignature;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TopicScopeTest {
    @Test
    void scopeCopiesSelectionAndDigestBindsOrderTypeAndTitleWithoutIdentityTruncation() {
        var source = new ArrayList<>(List.of(Long.MAX_VALUE, 2L));
        var scope = new TopicScope(TopicScopeType.SPACES, source);
        source.clear();
        assertThat(scope.ids()).containsExactly(Long.MAX_VALUE, 2L);
        assertThat(scope.digest()).isEqualTo(new TopicScope(TopicScopeType.SPACES, scope.ids()).digest());
        assertThat(scope.digest()).isNotEqualTo(new TopicScope(TopicScopeType.SPACES, List.of(2L, Long.MAX_VALUE)).digest());
        assertThat(scope.digest()).isNotEqualTo(new TopicScope(TopicScopeType.DOCUMENTS, scope.ids()).digest());
        assertThat(scope.creationDigest("标题")).isNotEqualTo(scope.creationDigest("另一标题"))
                .isNotEqualTo(RequestSignature.digest("标题"));
        assertThat(scope.toString()).doesNotContain(Long.toString(Long.MAX_VALUE));
        assertThatThrownBy(() -> scope.ids().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsEmptyDuplicatesAndValuesBeyondHardBounds() {
        for (var values : List.of(List.<Long>of(), List.of(1L, 1L), List.of(0L), List.of(-1L))) {
            assertThatThrownBy(() -> new TopicScope(TopicScopeType.DOCUMENTS, values)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(new TopicScope(TopicScopeType.SPACES, LongStream.rangeClosed(1, 5).boxed().toList()).ids()).hasSize(5);
        assertThatThrownBy(() -> new TopicScope(TopicScopeType.SPACES, LongStream.rangeClosed(1, 6).boxed().toList()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new TopicScope(TopicScopeType.DOCUMENTS, LongStream.rangeClosed(1, 50).boxed().toList()).ids()).hasSize(50);
        assertThatThrownBy(() -> new TopicScope(TopicScopeType.DOCUMENTS, LongStream.rangeClosed(1, 51).boxed().toList()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
