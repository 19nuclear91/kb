package com.zhishiku.kb.worker.parse.model;

/**
 * 结构化表格中的一个单元格。
 *
 * @param cellId 解析器提供的稳定单元格标识
 * @param rowIndex 单元格起始行，从零开始
 * @param columnIndex 单元格起始列，从零开始
 * @param rowSpan 跨越的行数
 * @param columnSpan 跨越的列数
 * @param text 单元格文本
 * @param source 单元格来源坐标
 */
public record TableCell(
        String cellId,
        int rowIndex,
        int columnIndex,
        int rowSpan,
        int columnSpan,
        String text,
        SourceLocation source) {

    public TableCell {
        cellId = cellId == null || cellId.isBlank() ? null : cellId.trim();
        if (rowIndex < 0 || columnIndex < 0) {
            throw new IllegalArgumentException("表格单元格行列索引不能为负数");
        }
        if (rowSpan <= 0 || columnSpan <= 0) {
            throw new IllegalArgumentException("表格单元格跨度必须为正数");
        }
        text = text == null ? "" : text;
        source = source == null ? SourceLocation.unknown() : source;
    }
}
