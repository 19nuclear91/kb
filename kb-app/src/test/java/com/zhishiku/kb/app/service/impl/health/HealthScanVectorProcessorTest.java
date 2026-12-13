package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.service.health.HealthFailure;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class HealthScanVectorProcessorTest {
    private static final UUID SCAN = UUID.fromString("73c03dd7-a6c6-4b85-953c-9ddb48a9b34b");

    @Test
    void aggregatesCanonicalDocumentPairsUsesBestMatchAndReturnsNoSimilarityScore() {
        var queries = mock(HealthScanVectorQueryService.class);
        var task = task(4, 3, 0.8, 4);
        when(queries.nearestNeighbors(task, 0, 4)).thenReturn(List.of(
                neighbor(1, 11, 21, 12L, 22L, 0.18),
                neighbor(1, 11, 21, 13L, 23L, 0.40),
                neighbor(2, 12, 22, 11L, 21L, 0.10),
                neighbor(3, 13, 23, 11L, 21L, 0.15)
        ));
        when(queries.nearestNeighbors(task, 3, 1)).thenReturn(List.of());
        var processor = new HealthScanVectorProcessor(queries);
        var renewals = new AtomicInteger();

        var candidates = processor.process(task, renewals::incrementAndGet);

        assertThat(candidates).containsExactly(
                new HealthScanRows.Candidate(11, 21, 12, 22, 1),
                new HealthScanRows.Candidate(11, 21, 13, 23, 2));
        assertThat(renewals.get()).isGreaterThanOrEqualTo(3);
        verify(queries).nearestNeighbors(task, 0, 4);
        verify(queries).nearestNeighbors(task, 3, 1);
    }

    @Test
    void enforcesStoredChunkAndCandidateBoundsBeforePublishing() {
        var queries = mock(HealthScanVectorQueryService.class);
        var task = task(2, 1, 0.5, 1);
        when(queries.nearestNeighbors(task, 0, 2)).thenReturn(List.of(
                neighbor(1, 11, 21, 12L, 22L, 0.1),
                neighbor(2, 12, 22, 13L, 23L, 0.2)
        ));

        var candidates = new HealthScanVectorProcessor(queries).process(task, () -> { });

        assertThat(candidates).containsExactly(new HealthScanRows.Candidate(11, 21, 12, 22, 1));
        verify(queries).nearestNeighbors(task, 0, 2);
        verifyNoMoreInteractions(queries);
    }

    @Test
    void invalidDistanceSelfPairOrUnexpectedRowsFailClosed() {
        var queries = mock(HealthScanVectorQueryService.class);
        var task = task(1, 2, 0.5, 2);
        when(queries.nearestNeighbors(task, 0, 1)).thenReturn(List.of(
                neighbor(1, 11, 21, 12L, 22L, Double.NaN)));

        assertThatThrownBy(() -> new HealthScanVectorProcessor(queries).process(task, () -> { }))
                .isInstanceOf(HealthFailure.class);
    }

    private static HealthScanRows.Task task(int chunkLimit, int neighbors, double threshold, int candidateLimit) {
        var now = OffsetDateTime.parse("2026-12-12T12:00:00+08:00");
        return new HealthScanRows.Task(SCAN, UUID.randomUUID(), 7, 3, 9, "remote-v1", 7,
                "a".repeat(64), threshold, 10, chunkLimit, neighbors, candidateLimit,
                "RUNNING", false, 1, UUID.randomUUID(), now.plusSeconds(30), 1,
                now.plusMinutes(5), now, now, null);
    }

    private static HealthScanRows.Neighbor neighbor(long chunk, long queryDoc, long queryVersion,
                                                     Long neighborDoc, Long neighborVersion, Double distance) {
        return new HealthScanRows.Neighbor(chunk, queryDoc, queryVersion, neighborDoc, neighborVersion, distance);
    }
}
