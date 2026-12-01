package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.aiusage.AiObservationProperties;
import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictRequestTombstoneEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictUsageEntity;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandType;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.enums.conflict.ConflictSettlementStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConflictContentServiceTest {
    private final ConflictAccess access = mock(ConflictAccess.class);
    private final KnowledgeConflictMapper mapper = mock(KnowledgeConflictMapper.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final ConflictContentService service = new ConflictContentService(access, mapper, new TransactionTemplate(manager), mock(AiObservationProperties.class));
    private final ConflictCheckEntity check = new ConflictCheckEntity();
    private final ConflictUsageEntity usage = new ConflictUsageEntity();
    private final HashMap<String, ConflictRequestTombstoneEntity> tombstones = new HashMap<>();

    @BeforeEach
    void setup() {
        check.setId(51L);
        check.setCreateRequestHash("a".repeat(64));
        check.setStatus(ConflictCheckState.COMPLETED);
        check.setFinishedAt(OffsetDateTime.now().minusDays(180));
        check.setContentExpiresAt(OffsetDateTime.now().minusSeconds(1));
        usage.setUsageId(UUID.randomUUID());
        usage.setSettlementStatus(ConflictSettlementStatus.SETTLED);
        when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(access.currentIdentity("token")).thenReturn(new ConflictAccess.CurrentIdentity(41, 8));
        when(mapper.lockById(51, 41)).thenReturn(check);
        when(mapper.lockRequest(anyString())).thenReturn(1);
        when(mapper.usagesByCheckForUpdate(51)).thenReturn(List.of(usage));
        when(mapper.tombstone(anyString())).thenAnswer(call -> tombstones.get(call.getArgument(0)));
        when(mapper.insertTombstone(any())).thenAnswer(call -> {
            var row = call.getArgument(0, ConflictRequestTombstoneEntity.class);
            tombstones.put(row.getRequestHash(), row);
            return 1;
        });
        when(mapper.deleteSettledContent(51, 41)).thenReturn(1);
        when(mapper.deleteExpiredContent(eq(51L), any())).thenReturn(1);
    }

    @Test
    void deletionDoesNotRequireSourceRightsAndRetryUsesOnlyPermanentRequestTombstone() {
        var command = new ConflictRequests.Command(UUID.randomUUID());
        var first = service.delete("token", 51, command);
        when(mapper.lockById(51, 41)).thenReturn(null);
        var replay = service.delete("token", 51, command);
        assertThat(replay).isEqualTo(first);
        assertThat(first.state()).isEqualTo(ConflictCommandState.CONTENT_ERASED);
        assertThat(tombstones.values()).extracting(ConflictRequestTombstoneEntity::getRequestType)
                .containsExactlyInAnyOrder(ConflictCommandType.CREATE, ConflictCommandType.DELETE_CONTENT);
        verify(mapper).deleteSettledContent(51, 41);
        verify(mapper, never()).sources(anyLong());
        verify(mapper, never()).deleteExpiredUsage(any(), any());
    }

    @Test
    void activeExecutionAndPendingSettlementPreventEarlyDeletion() {
        check.setStatus(ConflictCheckState.RUNNING);
        var command = new ConflictRequests.Command(UUID.randomUUID());
        assertThatThrownBy(() -> service.delete("token", 51, command)).isInstanceOfSatisfying(ConflictAccessFailure.class,
                error -> assertThat(error.errorCode()).isEqualTo(ConflictErrorCode.CHECK_NOT_TERMINAL));
        check.setStatus(ConflictCheckState.COMPLETED);
        usage.setSettlementStatus(ConflictSettlementStatus.REVIEW);
        assertThatThrownBy(() -> service.delete("token", 51, command)).isInstanceOfSatisfying(ConflictAccessFailure.class,
                error -> assertThat(error.errorCode()).isEqualTo(ConflictErrorCode.SETTLEMENT_PENDING));
        assertThat(tombstones).isEmpty();
        verify(mapper, never()).deleteSettledContent(anyLong(), anyLong());
    }

    @Test
    void automaticExpiryDeletesPersonalContentWithoutWaitingForUnconfirmedUsage() {
        usage.setSettlementStatus(ConflictSettlementStatus.PENDING);
        when(mapper.expiredContent(any(), eq(20))).thenReturn(List.of(check));
        service.expireBatch();
        verify(mapper).deleteExpiredContent(eq(51L), any());
        verify(mapper, never()).usagesByCheckForUpdate(anyLong());
        verify(mapper, never()).deleteExpiredUsage(any(), any());
        assertThat(tombstones).containsKey(check.getCreateRequestHash());
        assertThat(usage.getSettlementStatus()).isEqualTo(ConflictSettlementStatus.PENDING);
    }

    @Test
    void futureExpiryOrStillActiveRowsAreRecheckedBeforeDeletion() {
        check.setContentExpiresAt(OffsetDateTime.now().plusSeconds(1));
        when(mapper.expiredContent(any(), eq(20))).thenReturn(List.of(check));
        service.expireBatch();
        check.setContentExpiresAt(OffsetDateTime.now().minusSeconds(1));
        check.setStatus(ConflictCheckState.RUNNING);
        service.expireBatch();
        verify(mapper, never()).deleteExpiredContent(anyLong(), any());
        assertThat(tombstones).isEmpty();
    }

    @Test
    void settlementConfirmedWhileDeletionWaitsIsRecheckedUnderTheSameUsageLock() throws Exception {
        var locked = new java.util.concurrent.CountDownLatch(1);
        var confirmed = new java.util.concurrent.CountDownLatch(1);
        usage.setSettlementStatus(ConflictSettlementStatus.PENDING);
        when(mapper.usagesByCheckForUpdate(51)).thenAnswer(call -> {
            locked.countDown();
            assertThat(confirmed.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            return List.of(usage);
        });
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var deleted = executor.submit(() -> service.delete("token", 51, new ConflictRequests.Command(UUID.randomUUID())));
            try {
                assertThat(locked.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                verify(mapper, never()).deleteSettledContent(anyLong(), anyLong());
                usage.setSettlementStatus(ConflictSettlementStatus.SETTLED);
            } finally {
                confirmed.countDown();
            }
            assertThat(deleted.get(3, java.util.concurrent.TimeUnit.SECONDS).state()).isEqualTo(ConflictCommandState.CONTENT_ERASED);
        }
    }
}
