package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.domain.dto.conflict.ConflictAcceptedEvent;
import com.zhishiku.kb.app.service.conflict.ConflictCheckRunner;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConflictExecutionDispatchTest {
    @Test
    void dispatchQueuesOnlyOpaqueCheckIdentityAndDeduplicatesConcurrentCommitEvents() throws Exception {
        var scheduler = new ConflictExecutionScheduler(1, 1);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        ConflictCheckRunner runner = checkId -> {
            assertThat(checkId).isEqualTo(501);
            calls.incrementAndGet();
            started.countDown();
            await(release);
        };
        var dispatch = new ConflictExecutionDispatch(scheduler, runner);
        try {
            var event = new ConflictAcceptedEvent(501);
            TransactionSynchronizationManager.initSynchronization();
            dispatch.accepted(event);
            dispatch.accepted(event);
            assertThat(calls).hasValue(0);
            complete(TransactionSynchronization.STATUS_COMMITTED);

            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(calls).hasValue(1);
        } finally {
            release.countDown();
            scheduler.close();
        }
    }

    @Test
    void capacityExhaustionDoesNotInvokeRunnerOrCreateAnotherCheck() throws Exception {
        var scheduler = new ConflictExecutionScheduler(1, 0);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var dispatch = new ConflictExecutionDispatch(scheduler, checkId -> {
            calls.incrementAndGet();
            started.countDown();
            await(release);
        });
        try {
            TransactionSynchronizationManager.initSynchronization();
            dispatch.accepted(new ConflictAcceptedEvent(601));
            complete(TransactionSynchronization.STATUS_COMMITTED);
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            TransactionSynchronizationManager.initSynchronization();
            assertThatThrownBy(() -> dispatch.accepted(new ConflictAcceptedEvent(602)))
                    .isInstanceOf(ConflictAccessFailure.class);
            complete(TransactionSynchronization.STATUS_ROLLED_BACK);

            assertThat(calls).hasValue(1);
            assertThat(scheduler.isScheduled(602)).isFalse();
        } finally {
            release.countDown();
            scheduler.close();
        }
    }

    private static void complete(int status) {
        try {
            TransactionSynchronizationManager.getSynchronizations().forEach(callback -> callback.afterCompletion(status));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("test worker timed out");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("test worker interrupted", interrupted);
        }
    }
}
