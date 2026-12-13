package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.app.service.health.HealthScanTaskProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 限量读取 HNSW 近邻并将 chunk 距离规约为不含正文和分数的固定文档对。 */
@Service
@RequiredArgsConstructor
public class HealthScanVectorProcessor implements HealthScanTaskProcessor {
    private static final int QUERY_CHUNK_BATCH = 64;

    private final HealthScanVectorQueryService queries;

    @Override
    public List<HealthScanRows.Candidate> process(HealthScanRows.Task task, Runnable renewLease) {
        if (!"RUNNING".equals(task.state()) || task.scanId() == null || task.leaseOwner() == null
                || task.leaseUntil() == null || task.deadlineAt() == null || task.sourceLimit() <= 0
                || task.chunkLimit() <= 0 || task.neighborsPerSource() <= 0 || task.candidateLimit() <= 0
                || task.sourceLimit() > 10_000 || task.chunkLimit() > 10_000
                || task.neighborsPerSource() > 50 || task.candidateLimit() > 10_000
                || (long) task.chunkLimit() * task.neighborsPerSource() > 250_000
                || !Double.isFinite(task.minCosineSimilarity()) || task.minCosineSimilarity() <= 0
                || task.minCosineSimilarity() > 1) {
            throw HealthFailure.unavailable();
        }

        long afterChunkId = 0;
        int chunksRead = 0;
        Map<DocumentPair, PairMatch> matches = new HashMap<>();
        while (chunksRead < task.chunkLimit()) {
            renewLease.run();
            int queryLimit = Math.min(QUERY_CHUNK_BATCH, task.chunkLimit() - chunksRead);
            List<HealthScanRows.Neighbor> rows = queries.nearestNeighbors(task, afterChunkId, queryLimit);
            if (rows == null || rows.size() > queryLimit * task.neighborsPerSource()) {
                throw HealthFailure.unavailable();
            }
            if (rows.isEmpty()) {
                break;
            }
            long batchLastChunk = afterChunkId;
            Set<Long> seenChunks = new HashSet<>();
            Map<Long, Integer> neighborsByChunk = new HashMap<>();
            Map<Long, QuerySource> sourceByChunk = new HashMap<>();
            Set<Long> chunksWithoutNeighbors = new HashSet<>();
            for (var row : rows) {
                validateNeighbor(row, afterChunkId);
                batchLastChunk = Math.max(batchLastChunk, row.queryChunkId());
                seenChunks.add(row.queryChunkId());
                QuerySource source = new QuerySource(row.queryDocumentId(), row.queryVersionId());
                QuerySource previousSource = sourceByChunk.putIfAbsent(row.queryChunkId(), source);
                if (previousSource != null && !previousSource.equals(source)) {
                    throw HealthFailure.unavailable();
                }
                int neighborCount = neighborsByChunk.merge(row.queryChunkId(), 1, Integer::sum);
                if (neighborCount > task.neighborsPerSource() || seenChunks.size() > queryLimit) {
                    throw HealthFailure.unavailable();
                }
                if (row.neighborDocumentId() == null) {
                    if (neighborCount != 1 || !chunksWithoutNeighbors.add(row.queryChunkId())) {
                        throw HealthFailure.unavailable();
                    }
                    continue;
                }
                if (chunksWithoutNeighbors.contains(row.queryChunkId())) {
                    throw HealthFailure.unavailable();
                }
                double similarity = 1.0 - row.cosineDistance();
                if (similarity < task.minCosineSimilarity()) {
                    continue;
                }
                DocumentPair pair = DocumentPair.of(row.queryDocumentId(), row.queryVersionId(),
                        row.neighborDocumentId(), row.neighborVersionId());
                if (pair.leftDocumentId() == pair.rightDocumentId()) {
                    throw HealthFailure.unavailable();
                }
                matches.merge(pair, PairMatch.from(similarity), PairMatch::better);
            }
            if (seenChunks.isEmpty() || batchLastChunk <= afterChunkId) {
                throw HealthFailure.unavailable();
            }
            afterChunkId = batchLastChunk;
            chunksRead += seenChunks.size();
        }

        renewLease.run();
        var ordered = new ArrayList<>(matches.entrySet());
        ordered.sort(Map.Entry.<DocumentPair, PairMatch>comparingByValue(Comparator.reverseOrder())
                .thenComparing(Map.Entry.comparingByKey()));
        var candidates = new ArrayList<HealthScanRows.Candidate>();
        int limit = Math.min(task.candidateLimit(), ordered.size());
        for (int index = 0; index < limit; index++) {
            DocumentPair pair = ordered.get(index).getKey();
            candidates.add(new HealthScanRows.Candidate(pair.leftDocumentId(), pair.leftVersionId(),
                    pair.rightDocumentId(), pair.rightVersionId(), index + 1));
        }
        return List.copyOf(candidates);
    }

    private static void validateNeighbor(HealthScanRows.Neighbor row, long afterChunkId) {
        if (row == null || row.queryChunkId() <= afterChunkId || row.queryDocumentId() <= 0
                || row.queryVersionId() <= 0 || row.neighborDocumentId() == null
                && (row.neighborVersionId() != null || row.cosineDistance() != null)) {
            throw HealthFailure.unavailable();
        }
        if (row.neighborDocumentId() != null && (row.neighborDocumentId() <= 0 || row.neighborVersionId() == null
                || row.neighborVersionId() <= 0 || row.queryDocumentId() == row.neighborDocumentId()
                || row.cosineDistance() == null || !Double.isFinite(row.cosineDistance())
                || row.cosineDistance() < -1e-9 || row.cosineDistance() > 2.0 + 1e-9)) {
            throw HealthFailure.unavailable();
        }
    }

    private record DocumentPair(
            long leftDocumentId,
            long leftVersionId,
            long rightDocumentId,
            long rightVersionId
    ) implements Comparable<DocumentPair> {
        private static DocumentPair of(long queryDocumentId, long queryVersionId, long neighborDocumentId,
                                       long neighborVersionId) {
            return queryDocumentId < neighborDocumentId
                    ? new DocumentPair(queryDocumentId, queryVersionId, neighborDocumentId, neighborVersionId)
                    : new DocumentPair(neighborDocumentId, neighborVersionId, queryDocumentId, queryVersionId);
        }

        @Override
        public int compareTo(DocumentPair other) {
            int left = Long.compare(leftDocumentId, other.leftDocumentId);
            if (left != 0) {
                return left;
            }
            int right = Long.compare(rightDocumentId, other.rightDocumentId);
            if (right != 0) {
                return right;
            }
            int leftVersion = Long.compare(leftVersionId, other.leftVersionId);
            return leftVersion != 0 ? leftVersion : Long.compare(rightVersionId, other.rightVersionId);
        }
    }

    private record QuerySource(
            long documentId,
            long versionId
    ) {
    }

    private record PairMatch(
            double similarity
    ) implements Comparable<PairMatch> {
        private static PairMatch from(double similarity) {
            return new PairMatch(similarity);
        }

        private static PairMatch better(PairMatch left, PairMatch right) {
            return left.compareTo(right) >= 0 ? left : right;
        }

        @Override
        public int compareTo(PairMatch other) {
            return Double.compare(similarity, other.similarity);
        }
    }
}
