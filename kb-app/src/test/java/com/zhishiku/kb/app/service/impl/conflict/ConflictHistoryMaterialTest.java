package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.config.KnowledgeConflictProperties;
import com.zhishiku.kb.app.document.diff.mapper.DocumentDiffMapper;
import com.zhishiku.kb.app.document.diff.model.SnapshotBlock;
import com.zhishiku.kb.app.document.diff.model.SnapshotHeader;
import com.zhishiku.kb.app.domain.conflict.ConflictEvidenceEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictSourceEntity;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.enums.conflict.ConflictSnapshotState;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictEvidenceField;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConflictHistoryMaterialTest {
    private final DocumentDiffMapper snapshots = mock(DocumentDiffMapper.class);
    private final ConflictHistoryMaterial reader = new ConflictHistoryMaterial(snapshots, new KnowledgeConflictProperties(), new ObjectMapper());
    private final ConflictSourceEntity source = new ConflictSourceEntity();
    private final List<SnapshotBlock> blocks = List.of(
            new SnapshotBlock(0, "PARAGRAPH", "😀500元", "第一章", null, null, null, null, null, null, null),
            new SnapshotBlock(1, "TABLE", "费用表", null, 3, null, null, null, null, null, "[[\"费用\",\"500元\"]]"));

    @BeforeEach
    void setup() {
        var origin = new ConflictSnapshotBinding.Origin(ConflictSourceRole.MAIN, 1, 11, 20, 129, "parser", "1",
                4, ConflictApplicabilityKind.DATE, null, LocalDate.of(2026, 12, 31));
        var bound = new ConflictSnapshotBinding(new ObjectMapper()).bind(origin, blocks);
        source.setId(4L);
        source.setRole(ConflictSourceRole.MAIN);
        source.setDocumentId(1L);
        source.setVersionId(11L);
        source.setParseTaskId(20L);
        source.setParseGeneration(129L);
        source.setSnapshotState(ConflictSnapshotState.AVAILABLE);
        source.setParserIdentity(bound.material().parserIdentity());
        source.setStructureDigest(bound.material().structureDigest());
        source.setInputDigest(bound.inputDigest());
        source.setApplicabilityRevision(4L);
        source.setApplicabilityKind(ConflictApplicabilityKind.DATE);
        source.setEffectiveUntil(LocalDate.of(2026, 12, 31));
        when(snapshots.headers(1, 11, 11)).thenReturn(List.of(new SnapshotHeader(11, 1, "parser", "1", 20, 129, false, 2, 8, true)));
        when(snapshots.blocks(11)).thenReturn(blocks);
    }

    @Test
    void originalDatesAndUnicodeTablePositionsRemainExactAndPageUnknownStaysUnknown() {
        var material = reader.read(source);
        assertThat(material.effectiveUntil()).isEqualTo(LocalDate.of(2026, 12, 31));
        var body = new ConflictEvidenceEntity(null, 3L, 4L, ConflictSourceRole.MAIN, 0, ConflictEvidenceField.BODY,
                null, null, 1, 5, "500元");
        assertThat(reader.evidence(body, source, material).page()).isNull();
        var table = new ConflictEvidenceEntity(null, 3L, 4L, ConflictSourceRole.MAIN, 1, ConflictEvidenceField.TABLE_CELL,
                0, 1, 0, 4, "500元");
        assertThat(reader.evidence(table, source, material).page()).isEqualTo(3);
        table.setQuote("800元");
        assertThat(reader.evidence(table, source, material)).isNull();
        body.setStartCodePoint(2);
        assertThat(reader.evidence(body, source, material)).isNull();
    }

    @Test
    void parserGenerationOrSnapshotReplacementCannotSilentlyReuseOldEvidence() {
        source.setParseGeneration(130L);
        assertThat(reader.read(source)).isNull();
        source.setParseGeneration(129L);
        when(snapshots.blocks(11)).thenReturn(List.of(blocks.getFirst(),
                new SnapshotBlock(1, "TABLE", "费用表", null, 3, null, null, null, null, null, "[[\"费用\",\"800元\"]]")));
        assertThat(reader.read(source)).isNull();
    }

    @Test
    void missingSnapshotDiffersFromDependencyReadFailure() {
        when(snapshots.headers(1, 11, 11)).thenReturn(List.of());
        assertThat(reader.read(source)).isNull();
        when(snapshots.headers(1, 11, 11)).thenThrow(new IllegalStateException("private database details"));
        assertThatThrownBy(() -> reader.read(source)).isInstanceOfSatisfying(ConflictAccessFailure.class,
                error -> assertThat(error.errorCode()).isEqualTo(ConflictErrorCode.DEPENDENCY_UNAVAILABLE));
    }
}
