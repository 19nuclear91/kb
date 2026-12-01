package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.auth.service.AuthService;
import com.zhishiku.kb.app.config.KnowledgeConflictProperties;
import com.zhishiku.kb.app.document.applicability.model.UntilKind;
import com.zhishiku.kb.app.document.diff.mapper.DocumentDiffMapper;
import com.zhishiku.kb.app.document.diff.model.SnapshotBlock;
import com.zhishiku.kb.app.document.diff.model.SnapshotHeader;
import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictCommandReceiptEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictSourceEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictUsageEntity;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandType;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.enums.conflict.ConflictResultReason;
import com.zhishiku.kb.app.enums.conflict.ConflictSnapshotState;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import com.zhishiku.kb.common.security.QuotaPrincipal;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConflictCreateServiceTest {
    private final ConflictAccess access = mock(ConflictAccess.class);
    private final KnowledgeConflictMapper mapper = mock(KnowledgeConflictMapper.class);
    private final DocumentDiffMapper snapshots = mock(DocumentDiffMapper.class);
    private final AuthService auth = mock(AuthService.class);
    private final KnowledgeConflictProperties properties = properties();
    private final ConflictAccess.CurrentIdentity identity = new ConflictAccess.CurrentIdentity(41, 8);
    private final ConflictAccess.SourceRequest main = new ConflictAccess.SourceRequest(11, 101, 0);
    private final ConflictAccess.SourceRequest reference = new ConflictAccess.SourceRequest(22, 202, 3);
    private final List<ConflictAccess.AuthorizedSource> sources = List.of(
            authorized(ConflictSourceRole.MAIN, 0, 11, 101, 1, 0),
            authorized(ConflictSourceRole.REFERENCE, 0, 22, 202, 2, 3));
    private final AtomicReference<ConflictCheckEntity> storedCheck = new AtomicReference<>();
    private final AtomicReference<ConflictCommandReceiptEntity> storedReceipt = new AtomicReference<>();
    private final AtomicInteger ids = new AtomicInteger(700);
    private final List<ConflictSourceEntity> storedSources = new CopyOnWriteArrayList<>();
    private final List<ConflictPairEntity> storedPairs = new CopyOnWriteArrayList<>();
    private final List<ConflictUsageEntity> storedUsages = new CopyOnWriteArrayList<>();

    @Test
    void acceptsFixedScopeAndPersistsSourcesPairsAndUseFactsAtomically() {
        installInMemoryRepository(false);
        var request = request(UUID.randomUUID(), 22);

        var accepted = service().create("session", request);

        assertThat(accepted.checkId()).isEqualTo("701");
        assertThat(accepted.state()).isEqualTo(ConflictCheckState.PENDING);
        assertThat(accepted.acceptedAt()).isNotNull();
        assertThat(storedCheck.get().getPayloadHash()).hasSize(64);
        assertThat(storedCheck.get().getOwnerAuthEpoch()).isEqualTo(identity.authEpoch());
        assertThat(storedCheck.get().getConfigFingerprint()).hasSize(64);
        assertThat(storedSources).extracting(ConflictSourceEntity::getSnapshotState)
                .containsExactly(ConflictSnapshotState.AVAILABLE, ConflictSnapshotState.AVAILABLE);
        assertThat(storedSources).allSatisfy(source -> {
            assertThat(source.getStructureDigest()).hasSize(64);
            assertThat(source.getInputDigest()).hasSize(64);
        });
        verify(mapper).insertCheck(any(ConflictCheckEntity.class));
        verify(mapper, org.mockito.Mockito.times(2)).insertSource(any(ConflictSourceEntity.class));
        verify(mapper).insertPair(any());
        verify(mapper).insertUsage(any());
        verify(mapper).insertCommandReceipt(any());
    }

    @Test
    void matchingRetryAfterLostResponseReturnsTheSameAcceptanceWithoutRecreatingPairs() {
        installInMemoryRepository(false);
        UUID requestId = UUID.randomUUID();
        var first = service().create("session", request(requestId, 22));
        var replay = service().create("session", request(requestId, 22));

        assertThat(replay).isEqualTo(first);
        verify(mapper).insertCheck(any(ConflictCheckEntity.class));
        verify(mapper).insertPair(any());
        verify(mapper).insertCommandReceipt(any());
    }

    @Test
    void drainingStopsNewCreatesButKeepsOriginalReceiptRecoveryAvailable() {
        installInMemoryRepository(false);
        var original = request(UUID.randomUUID(), 22);
        var first = service().create("session", original);
        properties.setAccepting(false);
        assertThat(service().create("session", original)).isEqualTo(first);
        when(mapper.findByCreateRequest(ConflictCommandDigest.request(UUID.fromString("40000000-0000-4000-8000-000000000099"))))
                .thenReturn(null);
        assertFailure(ConflictErrorCode.FEATURE_DISABLED, () -> service().create("session",
                request(UUID.fromString("40000000-0000-4000-8000-000000000099"), 22)));
        verify(mapper).insertCheck(any());
    }

    @Test
    void sameRequestIdWithDifferentReferenceSetIsRejected() {
        installInMemoryRepository(false);
        UUID requestId = UUID.randomUUID();
        service().create("session", request(requestId, 22));

        assertFailure(ConflictErrorCode.IDEMPOTENCY_CONFLICT,
                () -> service().create("session", request(requestId, 23)));

        verify(mapper).insertCheck(any(ConflictCheckEntity.class));
        verify(mapper).insertPair(any());
    }

    @Test
    void tombstonedRequestCannotBeRecreated() {
        installInMemoryRepository(false);
        when(mapper.tombstone(any())).thenReturn(new com.zhishiku.kb.app.domain.conflict.ConflictRequestTombstoneEntity());

        assertFailure(ConflictErrorCode.REQUEST_RETIRED,
                () -> service().create("session", request(UUID.randomUUID(), 22)));

        verify(mapper, never()).insertCheck(any());
        verify(mapper, never()).insertPair(any());
    }

    @Test
    void anyPersistenceFailurePreventsSuccessfulReceiptAndIsMappedToSafeDependencyError() {
        installInMemoryRepository(false);
        when(mapper.insertPair(any())).thenThrow(new IllegalStateException("private database text"));

        assertFailure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE,
                () -> service().create("session", request(UUID.randomUUID(), 22)));

        verify(mapper, never()).insertCommandReceipt(any());
    }

    @Test
    void invalidVersionStringIsRejectedBeforeAnyPersistence() {
        installInMemoryRepository(false);
        var invalid = new ConflictRequests.Create(UUID.randomUUID(),
                new ConflictRequests.SourceSelection("011", "101", "0"),
                List.of(new ConflictRequests.SourceSelection("22", "202", "3")));

        assertFailure(ConflictErrorCode.VALIDATION_FAILED, () -> service().create("session", invalid));

        verify(mapper, never()).lockRequest(any());
        verify(mapper, never()).insertCheck(any());
    }

    @Test
    void missingOrStaleSnapshotKeepsThePairAndDoesNotReadBlocks() {
        installInMemoryRepository(false);
        when(snapshots.headers(11, 101, 101)).thenReturn(List.of(new SnapshotHeader(101, 1, null, null,
                112, 4, false, 0, 0, false)));

        var accepted = service().create("session", request(UUID.randomUUID(), 22));

        assertThat(accepted.state()).isEqualTo(ConflictCheckState.INCOMPLETE);
        assertThat(storedCheck.get().getContentExpiresAt()).isNotNull();
        assertThat(storedSources.getFirst().getSnapshotState()).isEqualTo(ConflictSnapshotState.MISSING);
        assertThat(storedSources.getFirst().getParseTaskId()).isNull();
        assertThat(storedSources.getFirst().getStructureDigest()).isNull();
        assertThat(storedPairs).singleElement().satisfies(pair -> {
            assertThat(pair.getStatus()).isEqualTo(ConflictPairState.UNAVAILABLE);
            assertThat(pair.getFailureCode()).isEqualTo(ConflictResultReason.SNAPSHOT_MISSING);
            assertThat(pair.getSendIntentAt()).isNull();
        });
        assertThat(storedUsages).singleElement().satisfies(usage -> {
            assertThat(usage.getUsageStatus()).isEqualTo(com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus.NOT_INVOKED);
            assertThat(usage.getSettlementStatus()).isEqualTo(com.zhishiku.kb.common.enums.conflict.ConflictSettlementStatus.NOT_REQUIRED);
            assertThat(usage.getExecutionFinalizedAt()).isNotNull();
        });
        verify(snapshots, never()).blocks(101);
    }

    @Test
    void truncatedSourceBecomesUnavailableWithoutReadingItsBlocks() {
        verifyUnavailableSource(new SnapshotHeader(202, 1, "parser", "1", 302, 2,
                        true, 1, 2, true), ConflictSnapshotState.TRUNCATED,
                ConflictResultReason.SNAPSHOT_TRUNCATED, 202);
    }

    @Test
    void emptySourceBecomesUnavailableWithoutReadingItsBlocks() {
        verifyUnavailableSource(new SnapshotHeader(202, 1, "parser", "1", 302, 2,
                        false, 0, 0, true), ConflictSnapshotState.EMPTY,
                ConflictResultReason.SNAPSHOT_EMPTY, 202);
    }

    @Test
    void oversizedSourceBecomesUnavailableWithoutReadingItsBlocks() {
        verifyUnavailableSource(new SnapshotHeader(202, 1, "parser", "1", 302, 2,
                        false, 4097, 2, true), ConflictSnapshotState.TOO_LARGE,
                ConflictResultReason.INPUT_TOO_LARGE, 202);
    }

    @Test
    void oversizedSourceBytePayloadBecomesUnavailableWithoutReadingItsBlocks() {
        installInMemoryRepository(false);
        when(snapshots.materialBytes(202)).thenReturn((long) properties.getRequestBytesLimit() + 1);

        service().create("session", request(UUID.randomUUID(), 22));

        assertThat(storedSources.get(1).getSnapshotState()).isEqualTo(ConflictSnapshotState.TOO_LARGE);
        assertThat(storedPairs.getFirst().getFailureCode()).isEqualTo(ConflictResultReason.INPUT_TOO_LARGE);
        verify(snapshots, never()).blocks(202);
    }

    @Test
    void oversizedHeaderCodePointCountBecomesUnavailableWithoutReadingItsBlocks() {
        installInMemoryRepository(false);
        properties.setSourceCodePointLimit(5);

        service().create("session", request(UUID.randomUUID(), 22));

        assertThat(storedSources.get(1).getSnapshotState()).isEqualTo(ConflictSnapshotState.TOO_LARGE);
        assertThat(storedPairs.getFirst().getFailureCode()).isEqualTo(ConflictResultReason.INPUT_TOO_LARGE);
        verify(snapshots, never()).blocks(202);
    }

    @Test
    void invalidBlockSequenceAndInvalidTableAreRetainedAsInvalidWithoutHashes() {
        installInMemoryRepository(false);
        when(snapshots.blocks(202)).thenReturn(List.of(new SnapshotBlock(4, "PARAGRAPH", "参考规定800元",
                "制度", 1, null, null, null, null, null, null)));

        service().create("session", request(UUID.randomUUID(), 22));

        assertThat(storedSources.get(1).getSnapshotState()).isEqualTo(ConflictSnapshotState.INVALID);
        assertThat(storedSources.get(1).getStructureDigest()).isNull();
        assertThat(storedSources.get(1).getInputDigest()).isNull();
        assertThat(storedPairs.getFirst().getFailureCode()).isEqualTo(ConflictResultReason.SNAPSHOT_INVALID);
    }

    @Test
    void malformedTableJsonIsRetainedAsInvalidWithoutAContentDigest() {
        installInMemoryRepository(false);
        when(snapshots.blocks(202)).thenReturn(List.of(new SnapshotBlock(0, "TABLE", "住宿标准",
                "制度", 1, null, null, null, null, "table-1", "not-json")));

        service().create("session", request(UUID.randomUUID(), 22));

        assertThat(storedSources.get(1).getSnapshotState()).isEqualTo(ConflictSnapshotState.INVALID);
        assertThat(storedSources.get(1).getStructureDigest()).isNull();
        assertThat(storedPairs.getFirst().getFailureCode()).isEqualTo(ConflictResultReason.SNAPSHOT_INVALID);
    }

    @Test
    void tableCellCodePointsAreIncludedInThePerSourceCharacterLimit() {
        installInMemoryRepository(false);
        properties.setSourceCodePointLimit(20);
        String cellText = "这张表格单元格文本超过来源字符上限";
        when(snapshots.headers(22, 202, 202)).thenReturn(List.of(new SnapshotHeader(202, 1, "test-parser", "1",
                302, 4, false, 1, "表格".length(), true)));
        when(snapshots.blocks(202)).thenReturn(List.of(new SnapshotBlock(0, "TABLE", "表格",
                "制度", 1, null, null, null, null, "table-1", "[[\"" + cellText + "\"]]")));

        service().create("session", request(UUID.randomUUID(), 22));

        assertThat(storedSources.get(1).getSnapshotState()).isEqualTo(ConflictSnapshotState.TOO_LARGE);
        assertThat(storedSources.get(1).getStructureDigest()).isNull();
        assertThat(storedPairs.getFirst().getFailureCode()).isEqualTo(ConflictResultReason.INPUT_TOO_LARGE);
    }

    @Test
    void snapshotReadFailureIsDependencyFailureAndNeverRecordedAsMissing() {
        installInMemoryRepository(false);
        when(snapshots.headers(22, 202, 202)).thenThrow(new IllegalStateException("storage details"));

        assertFailure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE,
                () -> service().create("session", request(UUID.randomUUID(), 22)));

        verify(mapper, never()).insertSource(any());
        verify(mapper, never()).insertPair(any());
        verify(mapper, never()).insertCommandReceipt(any());
    }

    @Test
    void snapshotBlockReadFailureIsNotStoredAsInvalidOrMissing() {
        installInMemoryRepository(false);
        when(snapshots.blocks(202)).thenThrow(new IllegalStateException("private storage detail"));

        assertFailure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE,
                () -> service().create("session", request(UUID.randomUUID(), 22)));

        verify(mapper, never()).insertSource(any());
        verify(mapper, never()).insertPair(any());
        verify(mapper, never()).insertCommandReceipt(any());
    }

    @Test
    void completeTableMaterialRemainsAvailableAndParticipatesInStructureDigest() {
        installInMemoryRepository(false);
        String tableText = "住宿标准";
        when(snapshots.headers(22, 202, 202)).thenReturn(List.of(new SnapshotHeader(202, 1, "test-parser", "1",
                302, 4, false, 1, tableText.length(), true)));
        when(snapshots.blocks(202)).thenReturn(List.of(new SnapshotBlock(0, "TABLE", tableText, "费用", 2,
                null, null, null, null, "table-1", "[[\"类别\",\"上限\"],[\"住宿\",\"800元\"]]")));

        service().create("session", request(UUID.randomUUID(), 22));

        assertThat(storedSources.get(1).getSnapshotState()).isEqualTo(ConflictSnapshotState.AVAILABLE);
        assertThat(storedSources.get(1).getStructureDigest()).hasSize(64);
        assertThat(storedSources.get(1).getInputDigest()).hasSize(64);
        assertThat(storedPairs.getFirst().getStatus()).isEqualTo(ConflictPairState.PENDING);
    }

    @Test
    void concurrentMatchingRequestsShareOneAcceptedRecordAndOnePair() throws Exception {
        installInMemoryRepository(true);
        UUID requestId = UUID.randomUUID();
        var request = request(requestId, 22);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<ConflictViewsResult> first = executor.submit(() -> {
                start.await();
                return new ConflictViewsResult(service().create("session", request));
            });
            Future<ConflictViewsResult> second = executor.submit(() -> {
                start.await();
                return new ConflictViewsResult(service().create("session", request));
            });
            start.countDown();

            assertThat(first.get().value()).isEqualTo(second.get().value());
            verify(mapper).insertCheck(any(ConflictCheckEntity.class));
            verify(mapper).insertPair(any());
            verify(mapper).insertCommandReceipt(any());
        } finally {
            executor.shutdownNow();
        }
    }

    private void installInMemoryRepository(boolean serializeRequests) {
        when(access.currentIdentity("session")).thenReturn(identity);
        when(access.authorizeCreate(identity, main, List.of(reference))).thenReturn(sources);
        when(auth.quotaPrincipal(41)).thenReturn(new QuotaPrincipal(41, 7));
        when(snapshots.headers(anyLong(), anyLong(), anyLong())).thenAnswer(call -> {
            long versionId = call.getArgument(1);
            long documentId = call.getArgument(0);
            String text = documentId == 11 ? "主文规定500元" : "参考规定800元";
            return List.of(new SnapshotHeader(versionId, 1, "test-parser", "1", versionId + 100,
                    4, false, 1, text.codePointCount(0, text.length()), true));
        });
        when(snapshots.materialBytes(anyLong())).thenReturn(128L);
        when(snapshots.blocks(anyLong())).thenAnswer(call -> {
            long versionId = call.getArgument(0);
            String text = versionId == 101 ? "主文规定500元" : "参考规定800元";
            return List.of(new SnapshotBlock(0, "PARAGRAPH", text, "制度", 1, 1, 1,
                    0, text.length(), "p1", null));
        });
        when(mapper.tombstone(any())).thenReturn(null);
        when(mapper.findByCreateRequest(any())).thenAnswer(call -> {
            ConflictCheckEntity existing = storedCheck.get();
            if (serializeRequests && existing != null) {
                requestLock.unlock();
            }
            return existing;
        });
        when(mapper.commandReceipt(any(), anyLong())).thenAnswer(call -> storedReceipt.get());
        when(mapper.insertCheck(any())).thenAnswer(call -> {
            ConflictCheckEntity check = call.getArgument(0);
            check.setId((long) ids.incrementAndGet());
            storedCheck.set(check);
            return 1;
        });
        when(mapper.insertSource(any())).thenAnswer(call -> {
            ConflictSourceEntity source = call.getArgument(0);
            source.setId((long) ids.incrementAndGet());
            storedSources.add(source);
            return 1;
        });
        when(mapper.insertUsage(any())).thenAnswer(call -> {
            storedUsages.add(call.getArgument(0));
            return 1;
        });
        when(mapper.insertPair(any())).thenAnswer(call -> {
            storedPairs.add(call.getArgument(0));
            return 1;
        });
        when(mapper.insertCommandReceipt(any())).thenAnswer(call -> {
            storedReceipt.set(call.getArgument(0));
            if (serializeRequests && requestLock.isHeldByCurrentThread()) {
                requestLock.unlock();
            }
            return 1;
        });
        when(mapper.lockRequest(any())).thenAnswer(call -> {
            if (serializeRequests) {
                requestLock.lock();
            }
            return 1;
        });
        when(mapper.finishUnavailableCheck(anyLong(), any(), any())).thenReturn(1);
    }

    private final ReentrantLock requestLock = new ReentrantLock();

    private ConflictCreateService service() {
        return new ConflictCreateService(access, mapper, snapshots, new ObjectMapper(), auth, properties, ignored -> { });
    }

    private void verifyUnavailableSource(SnapshotHeader header, ConflictSnapshotState state,
                                        ConflictResultReason reason, long versionId) {
        installInMemoryRepository(false);
        when(snapshots.headers(22, versionId, versionId)).thenReturn(List.of(header));

        service().create("session", request(UUID.randomUUID(), 22));

        assertThat(storedSources.get(1).getSnapshotState()).isEqualTo(state);
        assertThat(storedSources.get(1).getStructureDigest()).isNull();
        assertThat(storedSources.get(1).getInputDigest()).isNull();
        assertThat(storedPairs.getFirst().getStatus()).isEqualTo(ConflictPairState.UNAVAILABLE);
        assertThat(storedPairs.getFirst().getFailureCode()).isEqualTo(reason);
        verify(snapshots, never()).blocks(versionId);
    }

    private static KnowledgeConflictProperties properties() {
        var value = new KnowledgeConflictProperties();
        value.setEnabled(true);
        value.setSecret("0123456789abcdef0123456789abcdef");
        return value;
    }

    private static ConflictRequests.Create request(UUID requestId, long referenceDocumentId) {
        return new ConflictRequests.Create(requestId, selection(11, 101, 0),
                List.of(selection(referenceDocumentId, referenceDocumentId == 22 ? 202 : 203, 3)));
    }

    private static ConflictRequests.SourceSelection selection(long documentId, long versionId, long revision) {
        return new ConflictRequests.SourceSelection(Long.toString(documentId), Long.toString(versionId),
                Long.toString(revision));
    }

    private static ConflictAccess.AuthorizedSource authorized(ConflictSourceRole role, int ordinal, long documentId,
                                                               long versionId, long spaceId, long revision) {
        return new ConflictAccess.AuthorizedSource(41, role, ordinal, documentId, versionId, spaceId, revision,
                revision == 0 ? UntilKind.UNDECLARED : UntilKind.DATE, null,
                revision == 0 ? null : java.time.LocalDate.of(2026, 1, 1));
    }

    private static void assertFailure(ConflictErrorCode code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ConflictAccessFailure.class,
                error -> assertThat(error.errorCode()).isEqualTo(code));
    }

    private record ConflictViewsResult(com.zhishiku.kb.app.domain.vo.conflict.ConflictViews.Accepted value) {
    }
}
