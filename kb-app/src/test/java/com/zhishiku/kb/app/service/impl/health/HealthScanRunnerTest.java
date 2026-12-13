package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.config.HealthScanProperties;
import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.mapper.health.HealthScanMapper;
import com.zhishiku.kb.app.service.health.HealthScanTaskProcessor;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HealthScanRunnerTest {
    @Test
    void fixedWorkersAndBoundedQueueDoNotClaimBeyondConfiguredCapacity() throws Exception {
        var properties = new HealthScanProperties("0.82", 100, 100, 2, 20,
                2, 1, 1, 60, 10);
        var mapper = mock(HealthScanMapper.class);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var completed = new CountDownLatch(2);
        var claims = new AtomicInteger();
        when(mapper.claimNext(any(UUID.class), anyInt())).thenAnswer(call -> {
            int count = claims.incrementAndGet();
            return count <= 2 ? task(call.getArgument(0), count) : null;
        });
        var processor = (HealthScanTaskProcessor) (task, renew) -> {
            started.countDown();
            try {
                if (!release.await(2, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("test execution timed out");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("test execution interrupted");
            }
            return List.of();
        };
        var execution = mock(HealthScanExecutionTransactions.class);
        org.mockito.Mockito.doAnswer(call -> {
            completed.countDown();
            return null;
        }).when(execution).succeed(any(), any(UUID.class), any());
        var runner = new HealthScanRunner(properties, mapper, processor, execution);
        try {
            runner.dispatchOne();
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            runner.dispatchOne();
            runner.dispatchOne();
            verify(mapper, times(2)).claimNext(any(UUID.class), anyInt());
            release.countDown();
            assertThat(completed.await(2, TimeUnit.SECONDS)).isTrue();
            verify(execution, times(2)).succeed(any(), any(UUID.class), any());
        } finally {
            release.countDown();
            runner.close();
        }
    }

    @Test
    void schedulerRecoveryExpiresDeadlinesBeforeClaimingRestartableLeases() {
        var properties = new HealthScanProperties("0.82", 100, 100, 2, 20,
                2, 1, 1, 60, 10);
        var mapper = mock(HealthScanMapper.class);
        when(mapper.claimNext(any(UUID.class), anyInt())).thenReturn(null);
        var runner = new HealthScanRunner(properties, mapper, (task, renew) -> List.of(),
                mock(HealthScanExecutionTransactions.class));
        try {
            runner.recoverAndDispatch();
            var order = org.mockito.Mockito.inOrder(mapper);
            order.verify(mapper).expireDeadlineTasks();
            order.verify(mapper).deleteTerminalSources();
            order.verify(mapper).claimNext(any(UUID.class), anyInt());
        } finally {
            runner.close();
        }
    }

    @Test
    void revokedOrChangedSourcesFailTheAttemptWithoutPublishingCandidates() throws Exception {
        var properties = new HealthScanProperties("0.82", 100, 100, 2, 20,
                2, 1, 1, 60, 10);
        var mapper = mock(HealthScanMapper.class);
        var finished = new CountDownLatch(1);
        when(mapper.claimNext(any(UUID.class), anyInt())).thenAnswer(call -> task(call.getArgument(0), 1));
        var execution = mock(HealthScanExecutionTransactions.class);
        org.mockito.Mockito.doAnswer(call -> {
            finished.countDown();
            return null;
        }).when(execution).fail(any(), any(UUID.class));
        var processor = (HealthScanTaskProcessor) (task, renew) -> {
            throw new IllegalStateException("source qualification changed");
        };
        var runner = new HealthScanRunner(properties, mapper, processor, execution);
        try {
            runner.dispatchOne();
            assertThat(finished.await(2, TimeUnit.SECONDS)).isTrue();
            verify(execution).fail(any(), any(UUID.class));
            verify(execution, never()).succeed(any(), any(UUID.class), any());
        } finally {
            runner.close();
        }
    }

    private static HealthScanRows.Task task(UUID owner, int sequence) {
        var now = OffsetDateTime.parse("2026-12-12T12:00:00+08:00");
        return new HealthScanRows.Task(UUID.nameUUIDFromBytes(Integer.toString(sequence).getBytes()),
                UUID.randomUUID(), 7, 3, 9, "remote-v1", 7, "a".repeat(64), 0.82,
                100, 100, 2, 20, "RUNNING", false, sequence, owner, now.plusSeconds(10),
                1, now.plusSeconds(60), now, now, null);
    }
}
