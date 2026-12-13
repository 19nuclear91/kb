package com.zhishiku.kb.app.mapper.conflict;

import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictCommandReceiptEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictEvidenceEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictFindingEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictRequestTombstoneEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictReviewEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictSourceEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictUsageEntity;
import com.zhishiku.kb.app.domain.dto.conflict.ConflictCandidateRow;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.enums.conflict.ConflictResultReason;
import com.zhishiku.kb.common.enums.conflict.ConflictSettlementStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 冲突检查个人内容与独立用量的持久化接口；所有查询均由服务端归属及授权条件驱动。 */
@Mapper
public interface KnowledgeConflictMapper {
    com.zhishiku.kb.app.domain.dto.conflict.ConflictReadableSource readableSource(
            @Param("documentId") long documentId,
            @Param("versionId") long versionId,
            @Param("principalKeys") List<String> principalKeys,
            @Param("clearance") short clearance);

    List<ConflictCheckEntity> visibleChecks(@Param("ownerUserId") long ownerUserId,
                                           @Param("principalKeys") List<String> principalKeys,
                                           @Param("clearance") short clearance,
                                           @Param("beforeId") Long beforeId,
                                           @Param("limit") int limit);

    int lockRequest(@Param("key") String key);

    int insertCheck(@Param("row") ConflictCheckEntity row);

    ConflictCheckEntity findByCreateRequest(@Param("requestHash") String requestHash);

    ConflictCheckEntity lockById(@Param("checkId") long checkId,
                                 @Param("ownerUserId") long ownerUserId);

    ConflictCheckEntity lockForExecution(@Param("checkId") long checkId,
                                         @Param("pairId") long pairId);

    boolean ownerExists(@Param("checkId") long checkId,
                        @Param("ownerUserId") long ownerUserId);

    List<ConflictCandidateRow> candidates(@Param("principalKeys") List<String> principalKeys,
                                          @Param("clearance") short clearance,
                                          @Param("requireEdit") boolean requireEdit,
                                          @Param("keywordPattern") String keywordPattern,
                                          @Param("beforeId") Long beforeId,
                                          @Param("limit") int limit);

    ConflictCandidateRow candidateByIdentity(
            @Param("principalKeys")
            List<String> principalKeys,
            @Param("clearance")
            short clearance,
            @Param("requireEdit")
            boolean requireEdit,
            @Param("documentId")
            long documentId,
            @Param("versionId")
            long versionId
    );

    List<ConflictCheckEntity> listByOwner(@Param("ownerUserId") long ownerUserId,
                                          @Param("beforeId") Long beforeId,
                                          @Param("limit") int limit);

    int insertSource(@Param("row") ConflictSourceEntity row);

    List<ConflictSourceEntity> sources(@Param("checkId") long checkId);

    int insertPair(@Param("row") ConflictPairEntity row);

    ConflictPairEntity pairByExecution(@Param("executionId") UUID executionId);

    List<ConflictPairEntity> pairs(@Param("checkId") long checkId);

    boolean activeCheck(@Param("checkId") long checkId);

    List<ConflictPairEntity> expiredExecutions(@Param("now") OffsetDateTime now, @Param("afterId") long afterId,
                                              @Param("limit") int limit);

    int recordSendIntent(@Param("pairId") long pairId,
                         @Param("generation") long generation,
                         @Param("sendIntentAt") OffsetDateTime sendIntentAt,
                         @Param("deadline") OffsetDateTime deadline);

    int markUsageIntent(@Param("usageId") UUID usageId, @Param("reservation") long reservation,
                        @Param("settlementId") UUID settlementId);

    int finishPair(@Param("pairId") long pairId,
                   @Param("generation") long generation,
                   @Param("expectedState") ConflictPairState expectedState,
                   @Param("state") ConflictPairState state,
                   @Param("failureCode") ConflictResultReason failureCode,
                   @Param("finishedAt") OffsetDateTime finishedAt,
                   @Param("resultDigest") String resultDigest);

    int updateCheckState(@Param("checkId") long checkId,
                         @Param("expectedState") ConflictCheckState expectedState,
                         @Param("state") ConflictCheckState state,
                         @Param("startedAt") OffsetDateTime startedAt,
                         @Param("finishedAt") OffsetDateTime finishedAt,
                         @Param("contentExpiresAt") OffsetDateTime contentExpiresAt);

    int finishUnavailableCheck(@Param("checkId") long checkId,
                               @Param("finishedAt") OffsetDateTime finishedAt,
                               @Param("contentExpiresAt") OffsetDateTime contentExpiresAt);

    int insertFinding(@Param("row") ConflictFindingEntity row);

    List<ConflictFindingEntity> findings(@Param("pairId") long pairId);

    int insertEvidence(@Param("row") ConflictEvidenceEntity row);

    List<ConflictEvidenceEntity> evidence(@Param("findingId") long findingId);

    int insertReview(@Param("row") ConflictReviewEntity row);

    Long findingPair(@Param("checkId") long checkId, @Param("findingId") long findingId);

    List<Long> lockSourceVersions(@Param("checkId") long checkId, @Param("pairId") long pairId);

    List<Long> lockSourceDocuments(@Param("checkId") long checkId, @Param("pairId") long pairId);

    List<ConflictReviewEntity> reviews(@Param("findingId") long findingId);

    int insertUsage(@Param("row") ConflictUsageEntity row);

    ConflictUsageEntity lockUsage(@Param("usageId") UUID usageId);

    ConflictUsageEntity usageByExecutionDigest(@Param("executionDigest") String executionDigest);

    List<ConflictUsageEntity> usagesByCheckForUpdate(@Param("checkId") long checkId);

    List<UUID> pendingSettlements(@Param("after") UUID after, @Param("limit") int limit);

    int finalizeUsage(@Param("usageId") UUID usageId,
                      @Param("usageStatus") ConflictUsageStatus usageStatus,
                      @Param("promptTokens") Long promptTokens,
                      @Param("completionTokens") Long completionTokens,
                      @Param("totalTokens") Long totalTokens,
                      @Param("executionFinalizedAt") OffsetDateTime executionFinalizedAt,
                      @Param("retentionUntil") OffsetDateTime retentionUntil);

    int updateUsageSettlement(@Param("usageId") UUID usageId,
                              @Param("expectedStatus") ConflictSettlementStatus expectedStatus,
                              @Param("settlementStatus") ConflictSettlementStatus settlementStatus,
                              @Param("settlementId") UUID settlementId,
                              @Param("settlementReceipt") String settlementReceipt,
                              @Param("settledAt") OffsetDateTime settledAt,
                              @Param("retentionUntil") OffsetDateTime retentionUntil);

    int insertCommandReceipt(@Param("row") ConflictCommandReceiptEntity row);

    ConflictCommandReceiptEntity commandReceipt(@Param("requestHash") String requestHash,
                                                 @Param("ownerUserId") long ownerUserId);

    boolean commandExists(@Param("requestHash") String requestHash);

    int confirmLateUsage(@Param("usageId") UUID usageId,
                         @Param("usageStatus") ConflictUsageStatus usageStatus,
                         @Param("promptTokens") Long promptTokens,
                         @Param("completionTokens") Long completionTokens,
                         @Param("totalTokens") Long totalTokens);

    ConflictCommandReceiptEntity liveCommandReceipt(@Param("requestHash") String requestHash,
                                                    @Param("ownerUserId") long ownerUserId);

    ConflictRequestTombstoneEntity tombstone(@Param("requestHash") String requestHash);

    int insertTombstone(@Param("row") ConflictRequestTombstoneEntity row);

    List<ConflictCheckEntity> expiredContent(@Param("now") OffsetDateTime now,
                                             @Param("limit") int limit);

    int deleteExpiredContent(@Param("checkId") long checkId,
                             @Param("now") OffsetDateTime now);

    int deleteSettledContent(@Param("checkId") long checkId,
                             @Param("ownerUserId") long ownerUserId);

    List<ConflictUsageEntity> expiredUsage(@Param("now") OffsetDateTime now,
                                            @Param("limit") int limit);

    int initializeUsageRetention(@Param("days") int days, @Param("limit") int limit);

    int deleteExpiredUsage(@Param("usageId") UUID usageId,
                           @Param("now") OffsetDateTime now);
}
