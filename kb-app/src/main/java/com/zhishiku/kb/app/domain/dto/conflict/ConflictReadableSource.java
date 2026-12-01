package com.zhishiku.kb.app.domain.dto.conflict;

/** 已按当前固定版本view过滤的来源元数据，不包含正文。 */
public record ConflictReadableSource(
        long documentId,
        String title,
        String spaceName,
        long versionId,
        int versionNo,
        Long currentVersionId,
        long applicabilityRevision,
        boolean editable
) {
    @Override
    public String toString() {
        return "ConflictReadableSource[documentId=" + documentId + ", versionId=" + versionId + "]";
    }
}
