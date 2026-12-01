package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.document.diff.model.SnapshotBlock;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictMaterialIdentity;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictBlockKind;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 将已核验且有界的结构快照转换为不可变分析材料和来源摘要。 */
final class ConflictSnapshotBinding {
    private final ObjectMapper json;

    ConflictSnapshotBinding(ObjectMapper json) {
        this.json = json;
    }

    BoundSource bind(Origin origin, List<SnapshotBlock> rows) {
        List<ConflictProtocol.Block> blocks = rows.stream().map(this::block).toList();
        var source = new ConflictProtocol.Source(origin.role(), origin.documentId(), origin.versionId(),
                origin.applicabilityRevision(), origin.untilKind(), origin.effectiveFrom(), origin.effectiveUntil(),
                origin.taskId(), origin.generation(),
                ConflictMaterialIdentity.parserIdentity(origin.parserName(), origin.parserVersion()),
                ConflictMaterialIdentity.structureDigest(blocks), blocks);
        long codePoints = blocks.stream().mapToLong(ConflictSnapshotBinding::codePointCount).sum();
        return new BoundSource(source, ConflictMaterialIdentity.inputDigest(source), codePoints);
    }

    private static long codePointCount(ConflictProtocol.Block block) {
        long count = block.text().codePointCount(0, block.text().length());
        if (block.heading() != null) {
            count += block.heading().codePointCount(0, block.heading().length());
        }
        if (block.locator() != null) {
            count += block.locator().codePointCount(0, block.locator().length());
        }
        if (block.tableCells() != null) {
            for (List<String> row : block.tableCells()) {
                for (String cell : row) {
                    count += cell.codePointCount(0, cell.length());
                }
            }
        }
        return count;
    }

    private ConflictProtocol.Block block(SnapshotBlock row) {
        return new ConflictProtocol.Block(row.index(), ConflictBlockKind.valueOf(row.kind()), row.headingPath(),
                row.pageNo(), row.text(), row.lineStart(), row.lineEnd(), row.charStart(), row.charEnd(), row.locator(),
                cells(row.tableCellsJson()));
    }

    private List<List<String>> cells(String encoded) {
        if (encoded == null) {
            return null;
        }
        try {
            var table = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(encoded);
            if (table == null || !table.isArray()) {
                throw invalidTable();
            }
            List<List<String>> rows = new ArrayList<>();
            for (JsonNode row : table) {
                if (!row.isArray()) {
                    throw invalidTable();
                }
                List<String> cells = new ArrayList<>();
                for (JsonNode cell : row) {
                    if (!cell.isTextual()) {
                        throw invalidTable();
                    }
                    cells.add(cell.textValue());
                }
                rows.add(cells);
            }
            return rows;
        } catch (JsonProcessingException invalid) {
            throw invalidTable();
        }
    }

    private static IllegalArgumentException invalidTable() {
        return new IllegalArgumentException("表格快照无效");
    }

    record Origin(
            ConflictSourceRole role,
            long documentId,
            long versionId,
            long taskId,
            long generation,
            String parserName,
            String parserVersion,
            long applicabilityRevision,
            ConflictApplicabilityKind untilKind,
            LocalDate effectiveFrom,
            LocalDate effectiveUntil
    ) {
    }

    record BoundSource(
            ConflictProtocol.Source material,
            String inputDigest,
            long codePointCount
    ) {
    }
}
