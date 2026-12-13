package com.zhishiku.kb.app.mapper.health;

import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.support.MapperRowStub;
import com.zhishiku.kb.common.conversation.SourceKey;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** 扫描租约、固定来源和 HNSW 查询的静态映射检查；不执行 SQL 或连接数据库。 */
class HealthScanMappingTest {
    private static final String NAMESPACE = HealthScanMapper.class.getName() + ".";

    @Test
    void scanXmlLoadsAndBindsOnlyFixedIdentityAndBoundedScanInputs() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/health/HealthScanMapper.xml");
        assertThat(configuration.hasStatement(NAMESPACE + "acquireAdmissionLock")).isTrue();
        String sources = sql(configuration, "readableSources", Map.of(
                "spaceId", 9L, "spaceIds", List.of(9L), "principalKeys", List.of("1:7"),
                "clearance", (short) 3, "profileId", "remote-v1", "fingerprint", "f".repeat(64),
                "epoch", 7L, "sourceLimit", 20));
        String currentSources = sql(configuration, "currentReadableSources", Map.of(
                "scanId", UUID.randomUUID(), "spaceId", 9L, "spaceIds", List.of(9L),
                "principalKeys", List.of("1:7"), "clearance", (short) 3, "profileId", "remote-v1",
                "fingerprint", "f".repeat(64), "epoch", 7L));
        String insertSources = sql(configuration, "insertSources", Map.of("scanId", UUID.randomUUID(),
                "spaceId", 9L, "sources", List.of(new SourceKey(11, 21), new SourceKey(12, 22))));
        String claim = sql(configuration, "claimNext", Map.of("owner", UUID.randomUUID(), "leaseSeconds", 30));
        String expire = sql(configuration, "expireDeadlineTasks", Map.of());
        String release = sql(configuration, "releaseClaim", Map.of("scanId", UUID.randomUUID(),
                "owner", UUID.randomUUID(), "claimToken", 1L));
        String nearest = sql(configuration, "nearestNeighbors", Map.of("scanId", UUID.randomUUID(), "spaceId", 9L,
                "profileId", "remote-v1", "afterChunkId", 0L, "queryChunkLimit", 64,
                "neighborsPerSource", 20, "clearance", (short) 3));
        String visibleCandidates = sql(configuration, "candidateRows", Map.of("scanId", UUID.randomUUID(),
                "spaceId", 9L, "limit", 21));

        assertThat(sources).contains("d.current_version_id", "publication_evidence", "indexed_profile_id",
                        "indexed_fingerprint", "indexed_epoch", "indexed_chunk_count", "permission = 'view'",
                        "security_level <=", "limit ?", "for share of d, s, v")
                .doesNotContain("c.content", "title", "file_name");
        assertThat(currentSources).contains("d.current_version_id = source.version_id", "indexed_epoch = ?",
                        "permission = 'view'", "security_level <= ?", "for share of d, s, v")
                .doesNotContain("c.content", "title", "file_name");
        assertThat(insertSources).contains("values (?, ?, ?, ?) , (?, ?, ?, ?)")
                .doesNotContain("content", "title");
        assertThat(claim).contains("for update skip locked", "lease_until <=", "claim_token = task.claim_token + 1",
                        "lease_owner = ?", "make_interval", "returning task.scan_id");
        assertThat(expire).contains("deadline_at <=", "state = 'failed'", "lease_owner = null");
        assertThat(release).contains("deadline_at <=", "then 'failed' else 'queued'", "claim_token = ?");
        assertThat(nearest).contains("<=>", "order by c.embedding <=> query.embedding", "limit ?",
                        "security_level <= ?", "embedding_profile_id = ?", "source.version_id",
                        "c.doc_id <> query.query_document_id", "space_id = ?")
                .doesNotContain("c.content", "title", "bm25");
        assertThat(visibleCandidates).contains("result_current = true", "state = 'succeeded'",
                        "left_document.current_version_id = candidate.left_version_id",
                        "right_document.current_version_id = candidate.right_version_id", "limit ?")
                .doesNotContain("title", "content", "count(");
    }

    @Test
    void taskResultMappingPreservesUuidLongsAndLeaseFencingFacts() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/health/HealthScanMapper.xml");
        UUID scanId = UUID.randomUUID(), requestId = UUID.randomUUID(), owner = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.parse("2026-12-12T12:00:00+08:00");
        var row = new java.util.LinkedHashMap<String, Object>();
        row.put("scan_id", scanId);
        row.put("request_id", requestId);
        row.put("initiator_user_id", 9_007_199_254_740_993L);
        row.put("initiator_auth_epoch", 7L);
        row.put("space_id", 9_007_199_254_740_995L);
        row.put("embedding_profile_id", "remote-v1");
        row.put("embedding_epoch", 3L);
        row.put("config_fingerprint", "a".repeat(64));
        row.put("min_cosine_similarity", 0.82d);
        row.put("source_limit", 50);
        row.put("chunk_limit", 1000);
        row.put("neighbors_per_source", 20);
        row.put("candidate_limit", 100);
        row.put("state", "RUNNING");
        row.put("result_current", false);
        row.put("claim_token", 5L);
        row.put("lease_owner", owner);
        row.put("lease_until", now.plusSeconds(30));
        row.put("attempts", 2);
        row.put("deadline_at", now.plusMinutes(5));
        row.put("created_at", now);
        row.put("started_at", now);
        row.put("finished_at", null);

        var task = MapperRowStub.readOne(configuration, NAMESPACE + "byId", Map.of("scanId", scanId), row,
                HealthScanRows.Task.class);

        assertThat(task.scanId()).isEqualTo(scanId);
        assertThat(task.requestId()).isEqualTo(requestId);
        assertThat(task.initiatorUserId()).isEqualTo(9_007_199_254_740_993L);
        assertThat(task.spaceId()).isEqualTo(9_007_199_254_740_995L);
        assertThat(task.claimToken()).isEqualTo(5L);
        assertThat(task.leaseOwner()).isEqualTo(owner);
        assertThat(task.finishedAt()).isNull();
    }

    private static String sql(org.apache.ibatis.session.Configuration configuration, String id,
                              Map<String, Object> parameters) {
        return configuration.getMappedStatement(NAMESPACE + id).getBoundSql(parameters).getSql()
                .replaceAll("\\s+", " ").toLowerCase();
    }
}
