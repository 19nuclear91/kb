package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.auth.service.IdentityAuditService;
import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictCommandReceiptEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictReviewEntity;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.enums.conflict.ConflictFreshness;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.enums.conflict.ConflictReviewDecision;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConflictReviewServiceTest {
    private final ConflictAccess access = mock(ConflictAccess.class);
    private final ConflictHistoryService history = mock(ConflictHistoryService.class);
    private final KnowledgeConflictMapper mapper = mock(KnowledgeConflictMapper.class);
    private final IdentityAuditService audit = mock(IdentityAuditService.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final ConflictReviewService service = new ConflictReviewService(access, history, mapper, audit,
            new TransactionTemplate(manager), new ObjectMapper());
    private final ReentrantLock lock = new ReentrantLock();
    private final List<ConflictReviewEntity> revisions = new ArrayList<>();
    private final HashMap<String, ConflictCommandReceiptEntity> receipts = new HashMap<>();
    private int before;

    @BeforeEach
    void setup() {
        when(access.requireOwner("token", 51)).thenReturn(new ConflictAccess.CurrentIdentity(41, 8));
        when(mapper.lockRequest(anyString())).thenReturn(1);
        when(mapper.lockById(51, 41)).thenReturn(new ConflictCheckEntity());
        when(mapper.findingPair(51, 81)).thenReturn(71L);
        when(mapper.lockSourceVersions(51, 71)).thenReturn(List.of(11L, 12L));
        when(mapper.lockSourceDocuments(51, 71)).thenReturn(List.of(1L, 2L));
        when(history.detail("token", 51)).thenAnswer(call -> detail(ConflictFreshness.CURRENT, true));
        when(mapper.reviews(81)).thenAnswer(call -> List.copyOf(revisions));
        when(mapper.commandReceipt(anyString(), eq(41L))).thenAnswer(call -> receipts.get(call.getArgument(0)));
        when(mapper.insertReview(any())).thenAnswer(call -> {
            revisions.add(call.getArgument(0));
            return 1;
        });
        when(mapper.insertCommandReceipt(any())).thenAnswer(call -> {
            var row = call.getArgument(0, ConflictCommandReceiptEntity.class);
            receipts.put(row.getRequestHash(), row);
            return 1;
        });
        when(manager.getTransaction(any())).thenAnswer(call -> {
            lock.lock();
            before = revisions.size();
            return new SimpleTransactionStatus();
        });
        doAnswer(call -> {
            lock.unlock();
            return null;
        }).when(manager).commit(any());
        doAnswer(call -> {
            while (revisions.size() > before) {
                revisions.removeLast();
            }
            lock.unlock();
            return null;
        }).when(manager).rollback(any());
    }

    @Test
    void exactReplayIsOnceAndSubsequentOpinionRetainsOldRevisionWithoutAuditingReason() {
        var first = request("0", "个人敏感原因");
        var saved = service.save("token", 51, 81, first);
        assertThat(service.save("token", 51, 81, first)).isEqualTo(saved);
        var changed = service.save("token", 51, 81, request("1", "已核实条件"));
        assertThat(changed.revision()).isEqualTo("2");
        assertThat(revisions).extracting(ConflictReviewEntity::getReason).containsExactly("个人敏感原因", "已核实条件");
        verify(audit, times(2)).appendSuccess(any(), anyString(), eq(41L), eq(51L), eq("SAVE_REVIEW"), eq("{}"), eq("{}"));
    }

    @Test
    void permissionOrSourceLossBlocksEvenPreviouslySuccessfulRequestReplay() {
        var request = request("0", "原意见");
        service.save("token", 51, 81, request);
        when(history.detail("token", 51)).thenAnswer(call -> detail(ConflictFreshness.CURRENT, false));
        assertThatThrownBy(() -> service.save("token", 51, 81, request)).isInstanceOfSatisfying(ConflictAccessFailure.class,
                error -> assertThat(error.errorCode()).isEqualTo(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND));
        when(history.detail("token", 51)).thenAnswer(call -> detail(ConflictFreshness.NEEDS_RECHECK, false));
        assertThatThrownBy(() -> service.save("token", 51, 81, request)).isInstanceOfSatisfying(ConflictAccessFailure.class,
                error -> assertThat(error.errorCode()).isEqualTo(ConflictErrorCode.SOURCE_CHANGED));
        assertThat(revisions).hasSize(1);
    }

    @Test
    void concurrentSameExpectedRevisionHasOneWinner() throws Exception {
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> race(start, request("0", "原因甲")));
            var second = executor.submit(() -> race(start, request("0", "原因乙")));
            start.countDown();
            assertThat(List.of(first.get(3, TimeUnit.SECONDS), second.get(3, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("saved", "REVIEW_VERSION_CONFLICT");
        }
        assertThat(revisions).hasSize(1);
    }

    @Test
    void receiptFailureRollsBackOpinionAndNeverLeavesSuccessfulReceipt() {
        org.mockito.Mockito.doThrow(new IllegalStateException("unavailable")).when(mapper).insertCommandReceipt(any());
        assertThatThrownBy(() -> service.save("token", 51, 81, request("0", "意见"))).hasMessage("unavailable");
        assertThat(revisions).isEmpty();
        assertThat(receipts).isEmpty();
        verify(manager).rollback(any());
    }

    private String race(CountDownLatch start, ConflictRequests.Review request) throws Exception {
        if (!start.await(3, TimeUnit.SECONDS)) {
            throw new IllegalStateException("test timeout");
        }
        try {
            service.save("token", 51, 81, request);
            return "saved";
        } catch (ConflictAccessFailure failure) {
            return failure.errorCode().name();
        }
    }

    private static ConflictRequests.Review request(String expected, String reason) {
        return new ConflictRequests.Review(UUID.randomUUID(), expected, ConflictReviewDecision.NEEDS_REVIEW, reason);
    }

    private static ConflictViews.CheckDetail detail(ConflictFreshness freshness, boolean editable) {
        var finding = mock(ConflictViews.FindingDetail.class);
        when(finding.findingId()).thenReturn("81");
        var pair = new ConflictViews.PairDetail("71", null, ConflictPairState.COMPLETED, freshness, null, null, List.of(finding), editable);
        return new ConflictViews.CheckDetail(null, List.of(pair));
    }
}
