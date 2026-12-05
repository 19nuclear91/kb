package com.zhishiku.kb.app.service.impl.topic;

import com.zhishiku.kb.app.domain.req.topic.TopicRequests;
import com.zhishiku.kb.app.domain.vo.topic.TopicViews;
import com.zhishiku.kb.app.enums.topic.TopicError;
import com.zhishiku.kb.app.service.topic.TopicFailure;
import com.zhishiku.kb.common.enums.topic.ConversationKind;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TopicCreationTest {
    @Test
    void concurrentSameIntentCreatesOneCompleteScopeAndReplaySurvivesDisabledOrLoweredLimits() throws Exception {
        try (var f = new TopicWorkspaceFixture(); var threads = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var request = request("r", List.of("2", "1"));
            var first = threads.submit(() -> {
                start.await();
                return f.service.create(7, request);
            });
            var second = threads.submit(() -> {
                start.await();
                return f.service.create(7, request);
            });
            start.countDown();
            var results = List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS));
            assertThat(results.stream().filter(TopicViews.Created::replayed)).hasSize(1);
            assertThat(f.rows).hasSize(1);
            assertThat(f.headers).hasSize(1);
            assertThat(f.members.stream().map(member -> member.resourceId())).containsExactly(2L, 1L);
            f.properties.getTopic().setMaxSpaces(1);
            f.properties.getTopic().setEnabled(false);
            assertThat(f.service.create(7, request).replayed()).isTrue();
            status(() -> f.service.create(7, request("r", List.of("1", "2"))), 409);
            status(() -> f.service.create(7, request("new", List.of("1"))), 503);
            f.rows.get("7:r").setDeletedAt(Instant.now());
            status(() -> f.service.create(7, request), 404);
        }
    }

    @Test
    void memberFailureRollsBackAllRowsAndLostQualificationDoesNotSavePartialTopic() {
        try (var f = new TopicWorkspaceFixture()) {
            f.failSecondMember = true;
            status(() -> f.service.create(7, request("r", List.of("1", "2"))), 503);
            assertThat(f.rows).isEmpty();
            assertThat(f.headers).isEmpty();
            assertThat(f.members).isEmpty();
            assertThat(f.transactions.rollbacks).isEqualTo(1);
            f.failSecondMember = false;
            doThrow(new TopicFailure(TopicError.UNAVAILABLE_TARGET)).when(f.access).requireSelectable(any(), any());
            status(() -> f.service.create(7, request("r", List.of("1", "2"))), 404);
            assertThat(f.rows).isEmpty();
        }
    }

    @Test
    void normalConversationCollisionAndReducedNewCreationLimitAreRejected() {
        try (var f = new TopicWorkspaceFixture()) {
            var request = request("r", List.of("1", "2"));
            f.service.create(7, request);
            f.rows.get("7:r").setKind(ConversationKind.CHAT);
            status(() -> f.service.create(7, request), 409);
            f.properties.getTopic().setMaxSpaces(1);
            status(() -> f.service.create(7, request("new", List.of("1", "2"))), 400);
        }
    }

    @Test
    void ownerOnlyScopeStillReadsWhenCreationDisabledAndDoesNotExposeOtherUsers() {
        try (var f = new TopicWorkspaceFixture()) {
            var request = request("r", List.of("2", "1"));
            f.service.create(7, request);
            var row = f.rows.get("7:r");
            when(f.scopes.load(row)).thenReturn(request.scope());
            when(f.access.members(f.handle, request.scope())).thenReturn(List.of(
                    new TopicViews.Member(0, "UNAVAILABLE", null, null), new TopicViews.Member(1, "AVAILABLE", "1", "空间1")));
            f.properties.getTopic().setEnabled(false);
            assertThat(f.service.scope(7, row.getId()).members().getFirst().id()).isNull();
            status(() -> f.service.scope(999, row.getId()), 404);
            verify(f.scopes, never()).load(null);
            row.setKind(ConversationKind.CHAT);
            status(() -> f.service.scope(7, row.getId()), 404);
        }
    }

    private static TopicRequests.Create request(String request, List<String> spaces) {
        return new TopicRequests.Create("研究", request, TopicScopeType.SPACES, spaces, null);
    }

    private static void status(Runnable action, int expected) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(TopicFailure.class,
                failure -> assertThat(failure.httpStatus()).isEqualTo(expected));
    }
}
