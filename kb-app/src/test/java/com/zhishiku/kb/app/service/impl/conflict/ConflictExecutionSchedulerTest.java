package com.zhishiku.kb.app.service.impl.conflict;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ConflictExecutionSchedulerTest {
    @Test
    void boundsRunningAndQueuedChecksAndDeduplicatesRepeatedScheduling() throws Exception {
        var scheduler = new ConflictExecutionScheduler(1, 1);
        var firstStarted = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var secondStarted = new CountDownLatch(1);
        List<String> order = java.util.Collections.synchronizedList(new ArrayList<>());
        try {
            assertThat(scheduler.submit(101, () -> {
                order.add("first-start");
                firstStarted.countDown();
                await(releaseFirst);
                order.add("first-finish");
            }, ignored -> { })).isEqualTo(ConflictExecutionScheduler.Submission.ACCEPTED);
            assertThat(firstStarted.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(scheduler.submit(102, () -> {
                order.add("second-start");
                secondStarted.countDown();
            }, ignored -> { })).isEqualTo(ConflictExecutionScheduler.Submission.ACCEPTED);

            assertThat(scheduler.submit(102, () -> { }, ignored -> { }))
                    .isEqualTo(ConflictExecutionScheduler.Submission.ALREADY_SCHEDULED);
            assertThat(scheduler.submit(103, () -> { }, ignored -> { }))
                    .isEqualTo(ConflictExecutionScheduler.Submission.CAPACITY_EXHAUSTED);
            assertThat(scheduler.activeCount()).isEqualTo(1);
            assertThat(scheduler.queuedCount()).isEqualTo(1);

            releaseFirst.countDown();
            assertThat(secondStarted.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(order).containsExactly("first-start", "first-finish", "second-start");
        } finally {
            releaseFirst.countDown();
            scheduler.close();
        }
    }

    @Test
    void workerFailureIsReportedAndTheCapacitySlotIsReleasedForRetryablePendingWork() throws Exception {
        var scheduler = new ConflictExecutionScheduler(1, 0);
        var failureReported = new CountDownLatch(1);
        var failureCount = new AtomicInteger();
        var retried = new CountDownLatch(1);
        try {
            assertThat(scheduler.submit(201, () -> {
                throw new IllegalStateException("private payload");
            }, failedCheckId -> {
                assertThat(failedCheckId).isEqualTo(201);
                failureCount.incrementAndGet();
                failureReported.countDown();
            })).isEqualTo(ConflictExecutionScheduler.Submission.ACCEPTED);
            assertThat(failureReported.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(scheduler.submit(201, retried::countDown, ignored -> { }))
                    .isEqualTo(ConflictExecutionScheduler.Submission.ACCEPTED);
            assertThat(retried.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(failureCount).hasValue(1);
        } finally {
            scheduler.close();
        }
    }

    @Test
    void closingSchedulerReleasesQueuedReservationsAndDoesNotRunQueuedChecks() throws Exception {
        var scheduler = new ConflictExecutionScheduler(1, 1);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var queuedRan = new AtomicInteger();
        assertThat(scheduler.submit(301, () -> {
            started.countDown();
            await(release);
        }, ignored -> { })).isEqualTo(ConflictExecutionScheduler.Submission.ACCEPTED);
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(scheduler.submit(302, queuedRan::incrementAndGet, ignored -> { }))
                .isEqualTo(ConflictExecutionScheduler.Submission.ACCEPTED);

        scheduler.close();
        release.countDown();

        assertThat(queuedRan).hasValue(0);
        assertThat(scheduler.submit(302, queuedRan::incrementAndGet, ignored -> { }))
                .isEqualTo(ConflictExecutionScheduler.Submission.CAPACITY_EXHAUSTED);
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
