package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.config.KnowledgeConflictProperties;
import com.zhishiku.kb.app.document.applicability.model.UntilKind;
import com.zhishiku.kb.app.document.diff.mapper.DocumentDiffMapper;
import com.zhishiku.kb.app.document.diff.model.SnapshotBlock;
import com.zhishiku.kb.app.document.diff.model.SnapshotHeader;
import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictSourceEntity;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.enums.conflict.ConflictSnapshotState;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictMaterialIdentity;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConflictPreflightServiceTest {
    private static final long CHECK_ID = 71;
    private static final long PAIR_ID = 82;
    private static final UUID EXECUTION_ID = UUID.fromString("93446c7e-469d-4e45-b277-3bdd149df4ca");
    private static final long GENERATION = 129;

    private final ConflictAccess access = mock(ConflictAccess.class);
    private final KnowledgeConflictMapper mapper = mock(KnowledgeConflictMapper.class);
    private final DocumentDiffMapper snapshots = mock(DocumentDiffMapper.class);
    private final KnowledgeConflictProperties properties = properties();
    private final ConflictAccess.CurrentIdentity identity = new ConflictAccess.CurrentIdentity(41, 8);
    private final ConflictAccess.AuthorizedSource authorizedMain = authorized(ConflictSourceRole.MAIN, 0,
            11, 101, 0, null);
    private final ConflictAccess.AuthorizedSource authorizedReference = authorized(ConflictSourceRole.REFERENCE, 0,
            22, 202, 4, LocalDate.of(2027, 6, 30));
    private final SnapshotHeader mainHeader = header(101, 111, "主文档😀", false);
    private final SnapshotHeader referenceHeader = header(202, 222, "参考期限5个工作日", false);
    private final List<SnapshotBlock> mainBlocks = List.of(block(0, "主文档😀"));
    private final List<SnapshotBlock> referenceBlocks = List.of(block(0, "参考期限5个工作日"));
    private ConflictSourceEntity mainSource;
    private ConflictSourceEntity referenceSource;
    private ConflictCheckEntity check;
    private ConflictPairEntity pair;
    private ConflictPreflightService service;

    @BeforeEach
    void setUp() {
        mainSource = source(30, ConflictSourceRole.MAIN, 0, 11, 101, 0, mainHeader, mainBlocks);
        referenceSource = source(31, ConflictSourceRole.REFERENCE, 0, 22, 202, 4,
                referenceHeader, referenceBlocks);
        check = new ConflictCheckEntity();
        check.setId(CHECK_ID);
        check.setOwnerUserId(identity.userId());
        check.setOwnerAuthEpoch(identity.authEpoch());
        check.setStatus(ConflictCheckState.PENDING);
        pair = new ConflictPairEntity();
        pair.setId(PAIR_ID);
        pair.setCheckId(CHECK_ID);
        pair.setReferenceSourceId(referenceSource.getId());
        pair.setExecutionId(EXECUTION_ID);
        pair.setGeneration(GENERATION);
        pair.setStatus(ConflictPairState.PENDING);
        pair.setDeadlineAt(OffsetDateTime.parse("2026-11-30T12:00:00Z"));
        when(access.currentIdentity("active-session")).thenReturn(identity);
        when(access.requireExecutionIdentity(identity.userId(), identity.authEpoch())).thenReturn(identity);
        when(mapper.lockById(CHECK_ID, identity.userId())).thenReturn(check);
        when(mapper.lockForExecution(CHECK_ID, PAIR_ID)).thenReturn(check);
        when(mapper.sources(CHECK_ID)).thenReturn(List.of(mainSource, referenceSource));
        when(mapper.pairs(CHECK_ID)).thenReturn(List.of(pair));
        when(access.authorizeCreate(identity, request(mainSource), List.of(request(referenceSource))))
                .thenReturn(List.of(authorizedMain, authorizedReference));
        when(snapshots.headers(11, 101, 101)).thenReturn(List.of(mainHeader));
        when(snapshots.headers(22, 202, 202)).thenReturn(List.of(referenceHeader));
        when(snapshots.blocks(101)).thenReturn(mainBlocks);
        when(snapshots.blocks(202)).thenReturn(referenceBlocks);
        when(snapshots.materialBytes(101)).thenReturn(512L);
        when(snapshots.materialBytes(202)).thenReturn(768L);
        service = new ConflictPreflightService(access, mapper, snapshots, new ObjectMapper(), properties);
    }

    @Test
    void prepareReturnsCompleteUnicodeMaterialsOnlyAfterRebindingBothSources() {
        var prepared = service.prepare("active-session", CHECK_ID, PAIR_ID);

        assertThat(prepared.executionId()).isEqualTo(EXECUTION_ID);
        assertThat(prepared.generation()).isEqualTo(GENERATION);
        assertThat(prepared.actorId()).isEqualTo(41);
        assertThat(prepared.authEpoch()).isEqualTo(8);
        assertThat(prepared.main().role()).isEqualTo(ConflictSourceRole.MAIN);
        assertThat(prepared.reference().role()).isEqualTo(ConflictSourceRole.REFERENCE);
        assertThat(prepared.main().blocks().getFirst().text()).isEqualTo("主文档😀");
        assertThat(prepared.reference().blocks().getFirst().text()).isEqualTo("参考期限5个工作日");
        assertThat(prepared.reference().effectiveUntil()).isEqualTo(LocalDate.of(2027, 6, 30));
        assertThat(prepared.toString()).doesNotContain("主文档😀", "参考期限5个工作日");
    }

    @Test
    void publicationOrApplicabilityChangeRejectsPreparationBeforeMaterialsAreReturned() {
        when(access.authorizeCreate(identity, request(mainSource), List.of(request(referenceSource))))
                .thenThrow(new ConflictAccessFailure(
                        com.zhishiku.kb.app.enums.conflict.ConflictErrorCode.SOURCE_CHANGED, 409));

        assertFailure(ConflictPreflightFailure.Reason.SOURCE_CHANGED,
                () -> service.prepare("active-session", CHECK_ID, PAIR_ID));

        org.mockito.Mockito.verifyNoInteractions(snapshots);
    }

    @Test
    void permissionRevocationRejectsPreparationWithoutReturningAnySource() {
        when(access.authorizeCreate(identity, request(mainSource), List.of(request(referenceSource))))
                .thenThrow(new ConflictAccessFailure(
                        com.zhishiku.kb.app.enums.conflict.ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404));

        assertThatThrownBy(() -> service.prepare("active-session", CHECK_ID, PAIR_ID))
                .isInstanceOf(ConflictAccessFailure.class);
        org.mockito.Mockito.verifyNoInteractions(snapshots);
    }

    @Test
    void changedSnapshotContentOrParserGenerationRejectsPreparation() {
        when(snapshots.blocks(202)).thenReturn(List.of(block(0, "参考期限改为10个工作日")));

        assertFailure(ConflictPreflightFailure.Reason.SOURCE_CHANGED,
                () -> service.prepare("active-session", CHECK_ID, PAIR_ID));
    }

    @Test
    void changedSnapshotGenerationRejectsPreparationEvenWhenBlockTextMatches() {
        when(snapshots.headers(22, 202, 202)).thenReturn(List.of(new SnapshotHeader(202, 1, "test-parser", "1",
                223, 2, false, 1, "参考期限5个工作日".codePointCount(0, "参考期限5个工作日".length()), true)));

        assertFailure(ConflictPreflightFailure.Reason.SOURCE_CHANGED,
                () -> service.prepare("active-session", CHECK_ID, PAIR_ID));
    }

    @Test
    void permitPollingRequiresOriginalRunningExecutionAndRechecksTheSameSource() {
        check.setStatus(ConflictCheckState.RUNNING);
        pair.setStatus(ConflictPairState.RUNNING);
        pair.setSendIntentAt(OffsetDateTime.parse("2026-11-30T11:59:00Z"));

        service.requireCurrentPermit("active-session", CHECK_ID, PAIR_ID, EXECUTION_ID, GENERATION, 41, 8);

        assertThat(service).isNotNull();
        assertFailure(ConflictPreflightFailure.Reason.EXECUTION_NOT_READY,
                () -> service.requireCurrentPermit("active-session", CHECK_ID, PAIR_ID, EXECUTION_ID,
                        GENERATION + 1, 41, 8));
    }

    @Test
    void permitPollingRejectsAChangedAuthenticationEpoch() {
        check.setStatus(ConflictCheckState.RUNNING);
        pair.setStatus(ConflictPairState.RUNNING);
        pair.setSendIntentAt(OffsetDateTime.parse("2026-11-30T11:59:00Z"));
        when(access.currentIdentity("new-session")).thenReturn(new ConflictAccess.CurrentIdentity(41, 9));

        assertThatThrownBy(() -> service.requireCurrentPermit("new-session", CHECK_ID, PAIR_ID,
                EXECUTION_ID, GENERATION, 41, 8)).isInstanceOf(ConflictAccessFailure.class);
    }

    @Test
    void internalPermitUsesPersistedEpochAndNeverNeedsAnOriginalSessionToken() {
        check.setStatus(ConflictCheckState.RUNNING);
        pair.setStatus(ConflictPairState.RUNNING);
        pair.setSendIntentAt(OffsetDateTime.parse("2026-11-30T11:59:00Z"));

        service.requireCurrentPermit(CHECK_ID, PAIR_ID, EXECUTION_ID, GENERATION);

        org.mockito.Mockito.verify(access).requireExecutionIdentity(41, 8);
        org.mockito.Mockito.verify(access, org.mockito.Mockito.never()).currentIdentity(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void internalPermitRejectsChangedPersistedOwnerEpochBeforeReadingSources() {
        check.setStatus(ConflictCheckState.RUNNING);
        pair.setStatus(ConflictPairState.RUNNING);
        pair.setSendIntentAt(OffsetDateTime.parse("2026-11-30T11:59:00Z"));
        when(access.requireExecutionIdentity(41, 8)).thenThrow(
                new ConflictAccessFailure(com.zhishiku.kb.app.enums.conflict.ConflictErrorCode.IDENTITY_INVALID, 401));

        assertThatThrownBy(() -> service.requireCurrentPermit(CHECK_ID, PAIR_ID, EXECUTION_ID, GENERATION))
                .isInstanceOf(ConflictAccessFailure.class);

        org.mockito.Mockito.verifyNoInteractions(snapshots);
    }

    @Test
    void sourceReadFailureRemainsDependencyUnavailableDuringPreparation() {
        when(snapshots.blocks(202)).thenThrow(new IllegalStateException("storage internals"));

        assertFailure(ConflictPreflightFailure.Reason.DEPENDENCY_UNAVAILABLE,
                () -> service.prepare("active-session", CHECK_ID, PAIR_ID));
    }

    private static ConflictSourceEntity source(long id, ConflictSourceRole role, int ordinal, long documentId,
                                               long versionId, long revision, SnapshotHeader header,
                                               List<SnapshotBlock> blocks) {
        var origin = new ConflictSnapshotBinding.Origin(role, documentId, versionId, header.taskId(),
                header.executionGeneration(), header.parserName(), header.parserVersion(), revision,
                revision == 0 ? ConflictApplicabilityKind.UNDECLARED : ConflictApplicabilityKind.DATE,
                null, revision == 0 ? null : LocalDate.of(2027, 6, 30));
        var bound = new ConflictSnapshotBinding(new ObjectMapper()).bind(origin, blocks);
        var source = new ConflictSourceEntity();
        source.setId(id);
        source.setCheckId(CHECK_ID);
        source.setRole(role);
        source.setOrdinal(ordinal);
        source.setDocumentId(documentId);
        source.setVersionId(versionId);
        source.setParseTaskId(header.taskId());
        source.setParseGeneration(header.executionGeneration());
        source.setParserIdentity(ConflictMaterialIdentity.parserIdentity(header.parserName(), header.parserVersion()));
        source.setSnapshotState(ConflictSnapshotState.AVAILABLE);
        source.setStructureDigest(bound.material().structureDigest());
        source.setApplicabilityRevision(revision);
        source.setApplicabilityKind(revision == 0 ? ConflictApplicabilityKind.UNDECLARED
                : ConflictApplicabilityKind.DATE);
        source.setEffectiveFrom(null);
        source.setEffectiveUntil(revision == 0 ? null : LocalDate.of(2027, 6, 30));
        source.setInputDigest(bound.inputDigest());
        return source;
    }

    private static ConflictAccess.AuthorizedSource authorized(ConflictSourceRole role, int ordinal,
                                                              long documentId, long versionId, long revision,
                                                              LocalDate effectiveUntil) {
        return new ConflictAccess.AuthorizedSource(41, role, ordinal, documentId, versionId,
                role == ConflictSourceRole.MAIN ? 1 : 2, revision,
                revision == 0 ? UntilKind.UNDECLARED : UntilKind.DATE, null, effectiveUntil);
    }

    private static ConflictAccess.SourceRequest request(ConflictSourceEntity source) {
        return new ConflictAccess.SourceRequest(source.getDocumentId(), source.getVersionId(),
                source.getApplicabilityRevision());
    }

    private static SnapshotHeader header(long versionId, long taskId, String text, boolean truncated) {
        return new SnapshotHeader(versionId, 1, "test-parser", "1", taskId, 2, truncated, 1,
                text.codePointCount(0, text.length()), true);
    }

    private static SnapshotBlock block(int index, String text) {
        return new SnapshotBlock(index, "PARAGRAPH", text, "标题", 1, null, null,
                null, null, "page-1", null);
    }

    private static KnowledgeConflictProperties properties() {
        var properties = new KnowledgeConflictProperties();
        properties.setEnabled(true);
        properties.setSecret("0123456789abcdef0123456789abcdef");
        return properties;
    }

    private static void assertFailure(ConflictPreflightFailure.Reason expected, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ConflictPreflightFailure.class,
                failure -> assertThat(failure.reason()).isEqualTo(expected));
    }
}
