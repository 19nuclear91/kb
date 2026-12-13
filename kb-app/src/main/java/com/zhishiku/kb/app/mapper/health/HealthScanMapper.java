package com.zhishiku.kb.app.mapper.health;

import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.common.conversation.SourceKey;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.UUID;

/** 只确认目标空间存在与当前 profile/epoch 匹配的已发布向量，不返回文档或正文。 */
@Mapper
public interface HealthScanMapper {
    @Select("""
            SELECT EXISTS (
                SELECT 1
                  FROM kb_space s
                  JOIN kb_document d ON d.space_id = s.id
                  JOIN kb_document_version v ON v.id = d.current_version_id AND v.doc_id = d.id
                  JOIN kb_doc_chunk c ON c.doc_id = d.id AND c.version_id = v.id AND c.space_id = d.space_id
                 WHERE s.id = #{spaceId} AND s.archived = FALSE
                   AND d.status = 'published'
                   AND v.publication_evidence IN ('PUBLISHED', 'OBSERVED_CURRENT')
                   AND v.index_status = 'indexed'
                   AND v.indexed_profile_id = #{profileId}
                   AND v.indexed_fingerprint = #{fingerprint}
                   AND v.indexed_epoch = #{epoch}
                   AND c.embedding_profile_id = #{profileId}
                   AND c.embedding IS NOT NULL AND vector_dims(c.embedding) = 1024
                 LIMIT 1
            )
            """)
    boolean hasMatchingCurrentIndex(
            @Param("spaceId")
            long spaceId,
            @Param("profileId")
            String profileId,
            @Param("fingerprint")
            String fingerprint,
            @Param("epoch")
            long epoch
    );

    @Select("SELECT pg_advisory_xact_lock(913706, 49)")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE, timeout = 3)
    void acquireAdmissionLock();

    @Select("SELECT count(*) FROM kb_health_scan WHERE state IN ('QUEUED', 'RUNNING')")
    long countActiveScans();

    HealthScanRows.Task byRequestId(@Param("requestId") UUID requestId);

    HealthScanRows.Task activeBySpace(@Param("spaceId") long spaceId);

    HealthScanRows.Task latestAttemptBySpace(@Param("spaceId") long spaceId);

    HealthScanRows.Task currentResultBySpace(@Param("spaceId") long spaceId);

    int insertScan(@Param("scan") HealthScanRows.NewScan scan);

    List<SourceKey> readableSources(
            @Param("spaceId")
            long spaceId,
            @Param("spaceIds")
            List<Long> spaceIds,
            @Param("principalKeys")
            List<String> principalKeys,
            @Param("clearance")
            short clearance,
            @Param("profileId")
            String profileId,
            @Param("fingerprint")
            String fingerprint,
            @Param("epoch")
            long epoch,
            @Param("sourceLimit")
            int sourceLimit
    );

    int insertSources(
            @Param("scanId")
            UUID scanId,
            @Param("spaceId")
            long spaceId,
            @Param("sources")
            List<SourceKey> sources
    );

    HealthScanRows.Task byId(@Param("scanId") UUID scanId);

    HealthScanRows.Task lockById(@Param("scanId") UUID scanId);

    List<HealthScanRows.CandidateRead> candidateRows(
            @Param("scanId")
            UUID scanId,
            @Param("spaceId")
            long spaceId,
            @Param("limit")
            int limit
    );

    List<SourceKey> sources(@Param("scanId") UUID scanId);

    List<SourceKey> currentReadableSources(
            @Param("scanId")
            UUID scanId,
            @Param("spaceId")
            long spaceId,
            @Param("spaceIds")
            List<Long> spaceIds,
            @Param("principalKeys")
            List<String> principalKeys,
            @Param("clearance")
            short clearance,
            @Param("profileId")
            String profileId,
            @Param("fingerprint")
            String fingerprint,
            @Param("epoch")
            long epoch
    );

    List<HealthScanRows.Neighbor> nearestNeighbors(
            @Param("scanId")
            UUID scanId,
            @Param("spaceId")
            long spaceId,
            @Param("profileId")
            String profileId,
            @Param("afterChunkId")
            long afterChunkId,
            @Param("queryChunkLimit")
            int queryChunkLimit,
            @Param("neighborsPerSource")
            int neighborsPerSource,
            @Param("clearance")
            short clearance
    );

    int expireDeadlineTasks();

    int deleteTerminalSources();

    HealthScanRows.Task claimNext(
            @Param("owner")
            UUID owner,
            @Param("leaseSeconds")
            int leaseSeconds
    );

    int releaseClaim(
            @Param("scanId")
            UUID scanId,
            @Param("owner")
            UUID owner,
            @Param("claimToken")
            long claimToken
    );

    @Update("""
            UPDATE kb_health_scan SET lease_until = LEAST(deadline_at,
                    clock_timestamp() + make_interval(secs => #{leaseSeconds}))
             WHERE scan_id = #{scanId} AND state = 'RUNNING' AND lease_owner = #{owner}
               AND claim_token = #{claimToken} AND lease_until > clock_timestamp()
               AND deadline_at > clock_timestamp()
            """)
    int renewLease(
            @Param("scanId")
            UUID scanId,
            @Param("owner")
            UUID owner,
            @Param("claimToken")
            long claimToken,
            @Param("leaseSeconds")
            int leaseSeconds
    );

    int failClaim(
            @Param("scanId")
            UUID scanId,
            @Param("owner")
            UUID owner,
            @Param("claimToken")
            long claimToken
    );

    int deleteRetiredSources(
            @Param("spaceId")
            long spaceId,
            @Param("currentScanId")
            UUID currentScanId
    );

    int retireCurrentResult(@Param("spaceId") long spaceId);

    int insertCandidates(
            @Param("scanId")
            UUID scanId,
            @Param("spaceId")
            long spaceId,
            @Param("candidates")
            List<HealthScanRows.Candidate> candidates
    );

    int succeedClaim(
            @Param("scanId")
            UUID scanId,
            @Param("owner")
            UUID owner,
            @Param("claimToken")
            long claimToken
    );
}
