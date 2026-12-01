package com.zhishiku.kb.app.document.diff.model;

public record SnapshotHeader(long versionId, int versionNo, String parserName, String parserVersion,
                             long taskId, long executionGeneration, boolean truncated, int blockCount,
                             long charCount, boolean available) {
    public SnapshotHeader(long versionId, int versionNo, String parserName, String parserVersion,
                          boolean truncated, int blockCount, long charCount, boolean available) {
        this(versionId, versionNo, parserName, parserVersion, 1, 0, truncated, blockCount, charCount, available);
    }
}
