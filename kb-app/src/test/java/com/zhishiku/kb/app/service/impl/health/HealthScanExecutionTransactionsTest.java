package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.mapper.health.HealthScanMapper;
import com.zhishiku.kb.app.service.health.HealthFailure;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HealthScanExecutionTransactionsTest {
    private static final UUID SCAN = UUID.fromString("73c03dd7-a6c6-4b85-953c-9ddb48a9b34b");
    private static final UUID OWNER = UUID.fromString("2ca6df1f-d5ec-4c43-b33d-4a2ba81f9cb8");

    @Test
    void successfulPublishFencesClaimAndSwitchesPointerAfterCandidateWrite() {
        var mapper = mock(HealthScanMapper.class);
        var access = mock(HealthScanExecutionAccess.class);
        var task = task(OWNER, 4);
        when(mapper.lockById(SCAN)).thenReturn(task);
        when(mapper.insertCandidates(SCAN, 9, List.of(candidate()))).thenReturn(1);
        when(mapper.succeedClaim(SCAN, OWNER, 4)).thenReturn(1);
        var transactions = new HealthScanExecutionTransactions(mapper, access);

        transactions.succeed(task, OWNER, List.of(candidate()));

        InOrder order = inOrder(access, mapper);
        order.verify(access).requireCurrent(task);
        order.verify(mapper).lockById(SCAN);
        order.verify(mapper).retireCurrentResult(9);
        order.verify(mapper).insertCandidates(SCAN, 9, List.of(candidate()));
        order.verify(mapper).succeedClaim(SCAN, OWNER, 4);
        order.verify(mapper).deleteRetiredSources(9, SCAN);
    }

    @Test
    void staleLeaseOwnerOrTokenCannotRetireExistingResult() {
        var mapper = mock(HealthScanMapper.class);
        var access = mock(HealthScanExecutionAccess.class);
        var task = task(OWNER, 4);
        when(mapper.lockById(SCAN)).thenReturn(task(OWNER, 5));
        var transactions = new HealthScanExecutionTransactions(mapper, access);

        assertThatThrownBy(() -> transactions.succeed(task, OWNER, List.of(candidate())))
                .isInstanceOf(HealthFailure.class);

        verify(mapper, never()).retireCurrentResult(9);
        verify(mapper, never()).insertCandidates(SCAN, 9, List.of(candidate()));
    }

    @Test
    void malformedCandidateCannotBePersisted() {
        var mapper = mock(HealthScanMapper.class);
        var access = mock(HealthScanExecutionAccess.class);
        var task = task(OWNER, 4);
        var reversed = new HealthScanRows.Candidate(12, 22, 11, 21, 1);

        assertThatThrownBy(() -> new HealthScanExecutionTransactions(mapper, access).succeed(task, OWNER, List.of(reversed)))
                .isInstanceOf(HealthFailure.class);

        verify(mapper, never()).lockById(SCAN);
    }

    @Test
    void initiatorOrSourceRevalidationFailureLeavesPreviousResultUntouched() {
        var mapper = mock(HealthScanMapper.class);
        var access = mock(HealthScanExecutionAccess.class);
        var task = task(OWNER, 4);
        when(access.requireCurrent(task)).thenThrow(new HealthFailure(503, "UNAVAILABLE"));

        assertThatThrownBy(() -> new HealthScanExecutionTransactions(mapper, access)
                .succeed(task, OWNER, List.of(candidate()))).isInstanceOf(HealthFailure.class);

        verify(mapper, never()).lockById(SCAN);
        verify(mapper, never()).retireCurrentResult(9);
        verify(mapper, never()).insertCandidates(SCAN, 9, List.of(candidate()));
    }

    private static HealthScanRows.Task task(UUID owner, long token) {
        var now = OffsetDateTime.parse("2026-12-12T12:00:00+08:00");
        return new HealthScanRows.Task(SCAN, UUID.randomUUID(), 7, 3, 9, "remote-v1", 7,
                "a".repeat(64), 0.82, 100, 1000, 20, 100, "RUNNING", false,
                token, owner, now.plusSeconds(30), 1, now.plusMinutes(5), now, now, null);
    }

    private static HealthScanRows.Candidate candidate() {
        return new HealthScanRows.Candidate(11, 21, 12, 22, 1);
    }
}
