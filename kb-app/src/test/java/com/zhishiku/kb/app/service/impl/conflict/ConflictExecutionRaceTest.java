package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.aiusage.AiObservationProperties;
import com.zhishiku.kb.app.config.KnowledgeConflictProperties;
import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictCommandReceiptEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictUsageEntity;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.enums.conflict.ConflictResultReason;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictAnalysisStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictSettlementStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 共享内存锁模拟提交顺序；不据此推断真实 PostgreSQL 锁行为。 */
class ConflictExecutionRaceTest {
    private final KnowledgeConflictMapper mapper = mock(KnowledgeConflictMapper.class);
    private final ConflictAccess access = mock(ConflictAccess.class);
    private final ConflictPreflightService preflight = mock(ConflictPreflightService.class);
    private final ConflictAiClient ai = mock(ConflictAiClient.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final ReentrantLock lock = new ReentrantLock();
    private final TransactionTemplate transactions = new TransactionTemplate(manager);
    private final AiObservationProperties usageSettings = mock(AiObservationProperties.class);
    private final ConflictCheckRunnerImpl runner = new ConflictCheckRunnerImpl(mapper, preflight, ai,
            new KnowledgeConflictProperties(), usageSettings, new ObjectMapper().findAndRegisterModules(), transactions);
    private final ConflictCancelService cancel = new ConflictCancelService(access, mapper, usageSettings, transactions);
    private final ConflictCheckEntity check = new ConflictCheckEntity();
    private final ConflictPairEntity done = pair(70);
    private final ConflictPairEntity current = pair(71);
    private final ConflictPairEntity queued = pair(72);

    @BeforeEach
    void setup() {
        check.setId(51L);
        check.setOwnerUserId(41L);
        check.setStatus(ConflictCheckState.RUNNING);
        done.setStatus(ConflictPairState.COMPLETED);
        done.setFinishedAt(OffsetDateTime.now().minusMinutes(1));
        var identity = new ConflictAccess.CurrentIdentity(41, 8);
        when(access.requireOwner("token", 51)).thenReturn(identity);
        when(access.currentIdentity("token")).thenReturn(identity);
        when(usageSettings.getRetentionDays()).thenReturn(30);
        when(manager.getTransaction(any())).thenAnswer(call -> {
            lock.lock();
            return new SimpleTransactionStatus();
        });
        doAnswer(call -> {
            lock.unlock();
            return null;
        }).when(manager).commit(any());
        doAnswer(call -> {
            lock.unlock();
            return null;
        }).when(manager).rollback(any());
        when(mapper.lockRequest(anyString())).thenReturn(1);
        when(mapper.lockById(51, 41)).thenReturn(check);
        when(mapper.lockForExecution(eq(51L), anyLong())).thenReturn(check);
        when(mapper.activeCheck(51)).thenAnswer(call -> check.getStatus() == ConflictCheckState.RUNNING);
        var pairs = List.of(done, current, queued);
        when(mapper.pairs(51)).thenReturn(pairs);
        for (var pair : pairs) {
            when(mapper.pairByExecution(pair.getExecutionId())).thenReturn(pair);
            when(preflight.prepare(51, pair.getId())).thenReturn(mock(ConflictPreflightService.PreparedPair.class));
            var usage = new ConflictUsageEntity();
            usage.setDepartmentId(22L);
            when(mapper.lockUsage(pair.getUsageId())).thenReturn(usage);
        }
        when(mapper.recordSendIntent(anyLong(), anyLong(), any(), any())).thenAnswer(call -> {
            var row = pairs.stream().filter(pair -> pair.getId().equals(call.getArgument(0))).findFirst().orElseThrow();
            row.setStatus(ConflictPairState.RUNNING);
            row.setSendIntentAt(call.getArgument(2));
            row.setDeadlineAt(call.getArgument(3));
            return 1;
        });
        when(mapper.markUsageIntent(any(), anyLong(), any())).thenReturn(1);
        when(mapper.finishPair(anyLong(), anyLong(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            var row = pairs.stream().filter(pair -> pair.getId().equals(call.getArgument(0))).findFirst().orElseThrow();
            assertThat(row.getStatus()).isEqualTo(call.getArgument(2, ConflictPairState.class));
            row.setStatus(call.getArgument(3));
            row.setFinishedAt(call.getArgument(5));
            return 1;
        });
        when(mapper.finalizeUsage(any(), any(), any(), any(), any(), any(), any())).thenReturn(1);
        when(mapper.updateCheckState(anyLong(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            assertThat(check.getStatus()).isEqualTo(call.getArgument(1, ConflictCheckState.class));
            check.setStatus(call.getArgument(2));
            check.setFinishedAt(call.getArgument(4));
            check.setContentExpiresAt(call.getArgument(5));
            return 1;
        });
        var receipts = new HashMap<String, ConflictCommandReceiptEntity>();
        when(mapper.commandReceipt(anyString(), eq(41L))).thenAnswer(call -> receipts.get(call.getArgument(0)));
        when(mapper.insertCommandReceipt(any())).thenAnswer(call -> {
            var receipt = call.getArgument(0, ConflictCommandReceiptEntity.class);
            receipts.put(receipt.getRequestHash(), receipt);
            return 1;
        });
    }

    @Test
    void cancellationWinsAndLateResultOnlyConfirmsUsageWithoutStartingQueuedPair() throws Exception {
        var started = new CountDownLatch(1);
        var returned = new CountDownLatch(1);
        when(ai.run(any(), any())).thenAnswer(call -> {
            assertThat(lock.isHeldByCurrentThread()).isFalse();
            started.countDown();
            assertThat(returned.await(3, TimeUnit.SECONDS)).isTrue();
            return completed();
        });
        var command = new ConflictRequests.Command(UUID.randomUUID());
        try (var executor = Executors.newSingleThreadExecutor()) {
            var running = executor.submit(() -> runner.run(51));
            try {
                assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
                var receipt = cancel.cancel("token", 51, command);
                assertThat(receipt.state()).isEqualTo(ConflictCheckState.CANCELLED);
                assertThat(cancel.cancel("token", 51, command)).isEqualTo(receipt);
            } finally {
                returned.countDown();
            }
            running.get(3, TimeUnit.SECONDS);
        }
        assertThat(done.getStatus()).isEqualTo(ConflictPairState.COMPLETED);
        assertThat(current.getStatus()).isEqualTo(ConflictPairState.CANCELLED);
        assertThat(queued.getStatus()).isEqualTo(ConflictPairState.CANCELLED);
        assertThat(check.getContentExpiresAt()).isEqualTo(check.getFinishedAt().plusDays(180));
        verify(mapper).confirmLateUsage(current.getUsageId(), ConflictUsageStatus.KNOWN, 123L, 7L, 130L);
        verify(mapper, never()).insertFinding(any());
        verify(mapper).insertCommandReceipt(any());
        verify(ai).run(any(), any());
        verify(access, never()).authorizeCreate(any(ConflictAccess.CurrentIdentity.class), any(), any());
        verify(mapper).finalizeUsage(eq(queued.getUsageId()), eq(ConflictUsageStatus.NOT_INVOKED), isNull(), isNull(), isNull(), any(), any());
    }

    @Test
    void contentErasedBeforeLateResultStillConfirmsOnlyTheIndependentUsage() {
        var usage = detachedUsage();
        when(ai.run(any(), any())).thenAnswer(call -> {
            cancel.cancel("token", 51, new ConflictRequests.Command(UUID.randomUUID()));
            when(mapper.lockForExecution(51, current.getId())).thenReturn(null);
            when(mapper.pairByExecution(current.getExecutionId())).thenReturn(null);
            usage.setExecutionFinalizedAt(OffsetDateTime.now());
            return completed();
        });
        when(mapper.lockUsage(current.getUsageId())).thenReturn(usage);
        runner.run(51);
        verify(mapper).confirmLateUsage(current.getUsageId(), ConflictUsageStatus.KNOWN, 123L, 7L, 130L);
        verify(mapper, never()).insertFinding(any());
        verify(ai).run(any(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void detachedUsageRequiresOriginalDigestAndFinalizedExecution(boolean wrongDigest) {
        var usage = detachedUsage();
        if (wrongDigest) {
            usage.setExecutionDigest("f".repeat(64));
            usage.setExecutionFinalizedAt(OffsetDateTime.now());
        }
        when(ai.run(any(), any())).thenAnswer(call -> {
            when(mapper.lockForExecution(51, current.getId())).thenReturn(null);
            when(mapper.pairByExecution(current.getExecutionId())).thenReturn(null);
            return completed();
        });
        when(mapper.lockUsage(current.getUsageId())).thenReturn(usage);
        runner.run(51);
        verify(mapper, never()).confirmLateUsage(any(), any(), any(), any(), any());
        verify(mapper, never()).insertFinding(any());
    }

    private ConflictUsageEntity detachedUsage() {
        var usage = new ConflictUsageEntity();
        usage.setUsageId(current.getUsageId());
        usage.setExecutionDigest(ConflictCommandDigest.text(current.getExecutionId().toString()));
        usage.setDepartmentId(22L);
        usage.setUsageStatus(ConflictUsageStatus.UNKNOWN);
        usage.setSettlementStatus(ConflictSettlementStatus.SETTLED);
        return usage;
    }

    @Test
    void completionWinsAndCancellationReportsCompletedRatherThanRewritingFacts() {
        when(ai.run(any(), any())).thenReturn(completed());
        runner.run(51);
        var receipt = cancel.cancel("token", 51, new ConflictRequests.Command(UUID.randomUUID()));
        assertThat(receipt.state()).isEqualTo(ConflictCheckState.COMPLETED);
        assertThat(current.getStatus()).isEqualTo(ConflictPairState.COMPLETED);
        assertThat(queued.getStatus()).isEqualTo(ConflictPairState.COMPLETED);
        verify(mapper, never()).finishPair(anyLong(), anyLong(), any(), eq(ConflictPairState.CANCELLED),
                any(ConflictResultReason.class), any(), any());
        verify(ai, times(2)).run(any(), any());
    }

    private static ConflictProtocol.Outcome completed() {
        return new ConflictProtocol.Outcome(ConflictAnalysisStatus.COMPLETED, null, ConflictUsageStatus.KNOWN,
                123L, 7L, new ConflictProtocol.Result(List.of()));
    }

    private static ConflictPairEntity pair(long id) {
        var pair = new ConflictPairEntity();
        pair.setId(id);
        pair.setCheckId(51L);
        pair.setStatus(ConflictPairState.PENDING);
        pair.setExecutionId(UUID.randomUUID());
        pair.setUsageId(UUID.randomUUID());
        pair.setGeneration(129L);
        pair.setDeadlineAt(OffsetDateTime.now().plusMinutes(5));
        return pair;
    }
}
