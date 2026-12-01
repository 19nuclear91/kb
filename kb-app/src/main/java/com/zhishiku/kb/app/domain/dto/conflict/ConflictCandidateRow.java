package com.zhishiku.kb.app.domain.dto.conflict;

import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;

import java.time.LocalDate;

/** 已通过当前资源授权的候选资料投影。 */
public record ConflictCandidateRow(
        long documentId,
        String title,
        String spaceName,
        long versionId,
        int versionNo,
        long applicabilityRevision,
        ConflictApplicabilityKind applicabilityKind,
        LocalDate effectiveFrom,
        LocalDate effectiveUntil
) {
    @Override
    public String toString() {
        return "ConflictCandidateRow[documentId=" + documentId + "]";
    }
}
