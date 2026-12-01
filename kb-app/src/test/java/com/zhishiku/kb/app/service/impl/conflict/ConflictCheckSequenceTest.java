package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class ConflictCheckSequenceTest {
    private final ConflictCheckSequence sequence = new ConflictCheckSequence();

    @Test
    void executesPairsInOrderAndContinuesOnlyAfterAConfirmedTerminalState() {
        var first = pair(12, ConflictPairState.PENDING, null);
        var second = pair(11, ConflictPairState.PENDING, null);
        var store = new MemoryStore(List.of(first, second));
        List<Long> order = new ArrayList<>();

        sequence.run(51, store, (checkId, pair) -> {
            order.add(pair.getId());
            pair.setStatus(ConflictPairState.COMPLETED);
            return true;
        });

        assertThat(order).containsExactly(11L, 12L);
    }

    @Test
    void cancellationAfterOnePairStopsAllNotYetSentPairs() {
        var first = pair(11, ConflictPairState.PENDING, null);
        var second = pair(12, ConflictPairState.PENDING, null);
        var store = new MemoryStore(List.of(first, second));
        List<Long> executed = new ArrayList<>();

        sequence.run(52, store, (checkId, pair) -> {
            executed.add(pair.getId());
            pair.setStatus(ConflictPairState.COMPLETED);
            store.active.set(false);
            store.checkState = ConflictCheckState.CANCELLED;
            return true;
        });

        assertThat(executed).containsExactly(11L);
        assertThat(second.getStatus()).isEqualTo(ConflictPairState.PENDING);
        assertThat(second.getSendIntentAt()).isNull();
    }

    @Test
    void existingOrUnconfirmedSendIntentStopsRecoveryWithoutReplayingThatPair() {
        var lost = pair(11, ConflictPairState.RUNNING, OffsetDateTime.parse("2026-11-30T12:00:00Z"));
        var notSent = pair(12, ConflictPairState.PENDING, null);
        var store = new MemoryStore(List.of(lost, notSent));
        var attempted = new AtomicBoolean();

        sequence.run(53, store, (checkId, pair) -> {
            attempted.set(true);
            return true;
        });

        assertThat(attempted).isFalse();
        assertThat(lost.getStatus()).isEqualTo(ConflictPairState.RUNNING);
        assertThat(notSent.getStatus()).isEqualTo(ConflictPairState.PENDING);
    }

    @Test
    void uncertainPairResultLeavesLaterPairPendingForRecovery() {
        var first = pair(11, ConflictPairState.PENDING, null);
        var second = pair(12, ConflictPairState.PENDING, null);
        var store = new MemoryStore(List.of(first, second));
        List<Long> attempted = new ArrayList<>();

        sequence.run(54, store, (checkId, pair) -> {
            attempted.add(pair.getId());
            pair.setStatus(ConflictPairState.RUNNING);
            pair.setSendIntentAt(OffsetDateTime.parse("2026-11-30T12:00:00Z"));
            return false;
        });

        assertThat(attempted).containsExactly(11L);
        assertThat(second.getStatus()).isEqualTo(ConflictPairState.PENDING);
        assertThat(second.getSendIntentAt()).isNull();
    }

    private static ConflictPairEntity pair(long id, ConflictPairState state, OffsetDateTime intent) {
        var pair = new ConflictPairEntity();
        pair.setId(id);
        pair.setStatus(state);
        pair.setSendIntentAt(intent);
        return pair;
    }

    private static final class MemoryStore implements ConflictCheckSequence.PairStore {
        private final List<ConflictPairEntity> pairs;
        private final AtomicBoolean active = new AtomicBoolean(true);
        private ConflictCheckState checkState = ConflictCheckState.RUNNING;

        private MemoryStore(List<ConflictPairEntity> pairs) {
            this.pairs = pairs;
        }

        @Override
        public boolean isActive(long checkId) {
            return active.get() && (checkState == ConflictCheckState.PENDING || checkState == ConflictCheckState.RUNNING);
        }

        @Override
        public List<ConflictPairEntity> pairs(long checkId) {
            return pairs;
        }
    }
}
