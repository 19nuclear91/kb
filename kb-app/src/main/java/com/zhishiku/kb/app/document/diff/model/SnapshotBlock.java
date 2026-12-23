package com.zhishiku.kb.app.document.diff.model;

/** 表格 JSON 仅在受限计算线程中解析。 */
public record SnapshotBlock(int index, String kind, String text, String headingPath, Integer pageNo,
                            Integer lineStart, Integer lineEnd, Integer charStart, Integer charEnd,
                            String locator, String tableCellsJson, String tableStructureJson) {

    public SnapshotBlock(int index, String kind, String text, String headingPath, Integer pageNo,
                         Integer lineStart, Integer lineEnd, Integer charStart, Integer charEnd,
                         String locator, String tableCellsJson) {
        this(index, kind, text, headingPath, pageNo, lineStart, lineEnd, charStart, charEnd,
                locator, tableCellsJson, null);
    }
}
