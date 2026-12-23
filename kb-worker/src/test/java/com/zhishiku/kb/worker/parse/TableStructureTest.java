package com.zhishiku.kb.worker.parse;

import com.zhishiku.kb.worker.parse.model.DocumentBlock;
import com.zhishiku.kb.worker.parse.model.SourceLocation;
import com.zhishiku.kb.worker.parse.model.TableCell;
import com.zhishiku.kb.worker.parse.model.TableStructure;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TableStructureTest {

    @Test
    void keepsCellPositionSpanAndSourceWithoutChangingLegacyCells() {
        var structure = new TableStructure(2, 3, List.of(new TableCell(
                "cell-1", 0, 0, 2, 1, "标题", new SourceLocation(2, null,
                null, null, null, "#/tables/0/data/0/0"))));
        var block = new DocumentBlock(DocumentBlock.Kind.TABLE, "标题", 2, "章节",
                structure.cells().getFirst().source(), List.of(List.of("标题")), structure);

        assertThat(block.tableCells()).containsExactly(List.of("标题"));
        assertThat(block.tableStructure().cells().getFirst().rowSpan()).isEqualTo(2);
        assertThat(block.tableStructure().cells().getFirst().columnSpan()).isEqualTo(1);
    }

    @Test
    void rejectsInvalidCellBounds() {
        assertThatThrownBy(() -> new TableCell("cell", -1, 0, 1, 1, "x",
                SourceLocation.unknown())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TableCell("cell", 0, 0, 0, 1, "x",
                SourceLocation.unknown())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nonTableBlockDropsOptionalStructure() {
        var structure = new TableStructure(1, 1, List.of());
        var block = new DocumentBlock(DocumentBlock.Kind.PARAGRAPH, "text", null, null,
                SourceLocation.unknown(), List.of(), structure);

        assertThat(block.tableStructure()).isNull();
        assertThat(block.tableCells()).isEmpty();
    }

    @Test
    void rejectsUnboundedDimensionsAndCellCounts() {
        assertThatThrownBy(() -> new TableStructure(TableStructure.MAX_DIMENSION + 1, 1, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TableStructure(1, 1, java.util.Collections.nCopies(
                TableStructure.MAX_CELLS + 1,
                new TableCell("cell", 0, 0, 1, 1, "x", SourceLocation.unknown()))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
