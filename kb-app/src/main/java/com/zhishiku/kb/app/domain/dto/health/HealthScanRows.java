package com.zhishiku.kb.app.domain.dto.health;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 扫描命令、租约和只含固定来源身份的持久化行模型。 */
public final class HealthScanRows {
    private HealthScanRows() {
    }

    public record NewScan(
            UUID scanId,
            UUID requestId,
            long initiatorUserId,
            long initiatorAuthEpoch,
            long spaceId,
            String embeddingProfileId,
            long embeddingEpoch,
            String configFingerprint,
            double minCosineSimilarity,
            int sourceLimit,
            int chunkLimit,
            int neighborsPerSource,
            int candidateLimit,
            int deadlineSeconds
    ) {
    }

    public record Task(
            UUID scanId,
            UUID requestId,
            long initiatorUserId,
            long initiatorAuthEpoch,
            long spaceId,
            String embeddingProfileId,
            long embeddingEpoch,
            String configFingerprint,
            double minCosineSimilarity,
            int sourceLimit,
            int chunkLimit,
            int neighborsPerSource,
            int candidateLimit,
            String state,
            boolean resultCurrent,
            long claimToken,
            UUID leaseOwner,
            OffsetDateTime leaseUntil,
            int attempts,
            OffsetDateTime deadlineAt,
            OffsetDateTime createdAt,
            OffsetDateTime startedAt,
            OffsetDateTime finishedAt
    ) {
    }

    public record Candidate(
            long leftDocumentId,
            long leftVersionId,
            long rightDocumentId,
            long rightVersionId,
            int sortOrder
    ) {
    }

    public record Neighbor(
            long queryChunkId,
            long queryDocumentId,
            long queryVersionId,
            Long neighborDocumentId,
            Long neighborVersionId,
            Double cosineDistance
    ) {
    }

    public record CandidateRead(
            long leftDocumentId,
            long leftVersionId,
            long rightDocumentId,
            long rightVersionId,
            int sortOrder,
            boolean leftCurrent,
            boolean rightCurrent
    ) {
    }
}
