package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.config.KnowledgeConflictProperties;
import com.zhishiku.kb.app.document.diff.mapper.DocumentDiffMapper;
import com.zhishiku.kb.app.domain.conflict.ConflictEvidenceEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictSourceEntity;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.enums.conflict.ConflictSnapshotState;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictMaterialIdentity;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictEvidenceField;
import org.springframework.stereotype.Service;

import java.util.Objects;

/** 历史始终按原日期与解析身份重新绑定；无法核验不换源，读取失败不伪装缺失。 */
@Service
public class ConflictHistoryMaterial {
    private final DocumentDiffMapper snapshots;
    private final KnowledgeConflictProperties properties;
    private final ConflictSnapshotBinding binding;

    public ConflictHistoryMaterial(DocumentDiffMapper snapshots, KnowledgeConflictProperties properties, ObjectMapper json) {
        this.snapshots = snapshots;
        this.properties = properties;
        binding = new ConflictSnapshotBinding(json);
    }

    public ConflictProtocol.Source read(ConflictSourceEntity source) {
        if (source.getSnapshotState() != ConflictSnapshotState.AVAILABLE) {
            return null;
        }
        try {
            var headers = snapshots.headers(source.getDocumentId(), source.getVersionId(), source.getVersionId());
            if (headers == null) {
                throw new ConflictAccessFailure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
            }
            if (headers.size() != 1) {
                return null;
            }
            var header = headers.getFirst();
            if (!header.available() || header.truncated() || header.blockCount() < 1
                    || header.blockCount() > properties.getSourceBlockLimit() || header.charCount() > properties.getSourceCodePointLimit()
                    || !Objects.equals(source.getParseTaskId(), header.taskId())
                    || !Objects.equals(source.getParseGeneration(), header.executionGeneration())
                    || !Objects.equals(source.getParserIdentity(), ConflictMaterialIdentity.parserIdentity(header.parserName(), header.parserVersion()))
                    || snapshots.materialBytes(source.getVersionId()) > properties.getRequestBytesLimit()) {
                return null;
            }
            var rows = snapshots.blocks(source.getVersionId());
            if (rows == null) {
                throw new ConflictAccessFailure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
            }
            if (rows.size() != header.blockCount()) {
                return null;
            }
            try {
                var original = new ConflictSnapshotBinding.Origin(source.getRole(), source.getDocumentId(), source.getVersionId(),
                        header.taskId(), header.executionGeneration(), header.parserName(), header.parserVersion(),
                        source.getApplicabilityRevision(), source.getApplicabilityKind(), source.getEffectiveFrom(), source.getEffectiveUntil());
                var bound = binding.bind(original, rows);
                return bound.codePointCount() <= properties.getSourceCodePointLimit()
                        && Objects.equals(bound.inputDigest(), source.getInputDigest())
                        && Objects.equals(bound.material().structureDigest(), source.getStructureDigest()) ? bound.material() : null;
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        } catch (ConflictAccessFailure failure) {
            throw failure;
        } catch (RuntimeException unavailable) {
            throw new ConflictAccessFailure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
    }

    public ConflictViews.EvidenceDetail evidence(ConflictEvidenceEntity row, ConflictSourceEntity original,
                                                 ConflictProtocol.Source material) {
        try {
            if (material == null || !Objects.equals(row.getSourceId(), original.getId()) || row.getSide() != original.getRole()) {
                return null;
            }
            var block = material.blocks().get(row.getBlockIndex());
            String text;
            if (row.getField() == ConflictEvidenceField.BODY && row.getRowIndex() == null && row.getColumnIndex() == null) {
                text = block.text();
            } else if (row.getField() == ConflictEvidenceField.TABLE_CELL) {
                text = block.tableCells().get(row.getRowIndex()).get(row.getColumnIndex());
            } else {
                return null;
            }
            if (row.getEndCodePoint() <= row.getStartCodePoint()) {
                return null;
            }
            String quote = text.substring(text.offsetByCodePoints(0, row.getStartCodePoint()), text.offsetByCodePoints(0, row.getEndCodePoint()));
            if (!quote.equals(row.getQuote())) {
                return null;
            }
            return new ConflictViews.EvidenceDetail(row.getSide(), row.getBlockIndex(), row.getField(), row.getRowIndex(),
                    row.getColumnIndex(), row.getStartCodePoint(), row.getEndCodePoint(), quote, block.heading(), block.page());
        } catch (IndexOutOfBoundsException | NullPointerException invalid) {
            return null;
        }
    }
}
