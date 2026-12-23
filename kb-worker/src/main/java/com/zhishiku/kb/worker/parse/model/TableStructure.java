package com.zhishiku.kb.worker.parse.model;

import java.util.List;

/**
 * 解析器无关的结构化表格信息；二维单元格视图由 DocumentBlock.tableCells 保留。
 *
 * @param rowCount 表格行数
 * @param columnCount 表格列数
 * @param cells 具有位置和跨度信息的单元格
 */
public record TableStructure(
        int rowCount,
        int columnCount,
        List<TableCell> cells) {

    public static final int MAX_DIMENSION = 10_000;
    public static final int MAX_CELLS = 10_000;

    public TableStructure {
        if (rowCount < 0 || columnCount < 0
                || rowCount > MAX_DIMENSION || columnCount > MAX_DIMENSION) {
            throw new IllegalArgumentException("表格行列数超出允许范围");
        }
        cells = cells == null ? List.of() : List.copyOf(cells);
        if (cells.size() > MAX_CELLS) {
            throw new IllegalArgumentException("表格单元格数量超出允许范围");
        }
        for (TableCell cell : cells) {
            if ((long) cell.rowIndex() + cell.rowSpan() > rowCount
                    || (long) cell.columnIndex() + cell.columnSpan() > columnCount) {
                throw new IllegalArgumentException("表格单元格位置超出行列范围");
            }
        }
    }
}
