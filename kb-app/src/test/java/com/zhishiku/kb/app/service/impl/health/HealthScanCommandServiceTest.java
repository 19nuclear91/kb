package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.config.HealthScanProperties;
import com.zhishiku.kb.app.document.service.DocumentVersionAccessService;
import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.domain.vo.health.HealthScanStatusVo;
import com.zhishiku.kb.app.mapper.health.HealthScanMapper;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.security.PermissionScope;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HealthScanCommandServiceTest {
    private static final UUID REQUEST = UUID.fromString("ef25260a-d692-4ac7-9d1a-44b239eaccf1");
    private static final UUID SCAN = UUID.fromString("73c03dd7-a6c6-4b85-953c-9ddb48a9b34b");
    private static final SourceKey SOURCE = new SourceKey(11, 21);

    @Test
    void createsOneIdempotentTaskAndAtomicallyFreezesOnlyCurrentReadableSourceIds() {
        var fixture = fixture();
        when(fixture.mapper().readableSources(9, List.of(9L), List.of("1:7"), (short) 3,
                "remote-v1", "f".repeat(64), 7, 1000)).thenReturn(List.of(SOURCE));
        when(fixture.versions().visible(any(PermissionService.PrincipalHandle.class), any(), any()))
                .thenReturn(Set.of(SOURCE));
        var inserted = new AtomicReference<HealthScanRows.NewScan>();
        when(fixture.mapper().insertScan(any())).thenAnswer(call -> {
            inserted.set(call.getArgument(0));
            return 1;
        });
        when(fixture.mapper().insertSources(any(UUID.class), org.mockito.ArgumentMatchers.eq(9L),
                org.mockito.ArgumentMatchers.eq(List.of(SOURCE)))).thenReturn(1);
        when(fixture.mapper().byId(any(UUID.class))).thenAnswer(call -> task(call.getArgument(0), "QUEUED", false));

        var receipt = fixture.service().create(9, "session-token", REQUEST.toString());

        assertThat(receipt.scanId()).isEqualTo(inserted.get().scanId().toString());
        assertThat(receipt.status()).isEqualTo("QUEUED");
        assertThat(receipt.replayed()).isFalse();
        var scan = org.mockito.ArgumentCaptor.forClass(HealthScanRows.NewScan.class);
        verify(fixture.mapper()).insertScan(scan.capture());
        assertThat(scan.getValue().initiatorUserId()).isEqualTo(7);
        assertThat(scan.getValue().initiatorAuthEpoch()).isEqualTo(3);
        assertThat(scan.getValue().spaceId()).isEqualTo(9);
        verify(fixture.mapper()).insertSources(inserted.get().scanId(), 9, List.of(SOURCE));
    }

    @Test
    void requestReplayReturnsOriginalWithoutCreatingSourcesOrRecheckingReadiness() {
        var fixture = fixture();
        when(fixture.mapper().byRequestId(REQUEST)).thenReturn(task("RUNNING", false));

        var receipt = fixture.service().create(9, "session-token", REQUEST.toString());

        assertThat(receipt.scanId()).isEqualTo(SCAN.toString());
        assertThat(receipt.status()).isEqualTo("RUNNING");
        assertThat(receipt.replayed()).isTrue();
        verify(fixture.mapper(), never()).insertScan(any());
        verify(fixture.mapper(), never()).insertSources(any(), any(Long.class), any());
        verify(fixture.readiness(), never()).require(9);
    }

    @Test
    void concurrentSpaceTaskAndGlobalCapacityRejectWithoutScanning() {
        var active = fixture();
        when(active.mapper().activeBySpace(9)).thenReturn(task("RUNNING", false));
        assertConflict(active);
        verify(active.mapper(), never()).readableSources(org.mockito.ArgumentMatchers.anyLong(), any(), any(),
                org.mockito.ArgumentMatchers.anyShort(), any(), any(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyInt());

        var full = fixture();
        when(full.mapper().countActiveScans()).thenReturn(4L);
        assertUnavailable(full);
        verify(full.readiness(), never()).require(9);
    }

    @Test
    void conflictingRequestIdentityAndEmptySourceSetNeverProduceSuccessTask() {
        var conflict = fixture();
        when(conflict.mapper().byRequestId(REQUEST)).thenReturn(taskFor(REQUEST, 8, 9, "SUCCEEDED"));
        assertConflict(conflict);

        var noSources = fixture();
        when(noSources.mapper().readableSources(9, List.of(9L), List.of("1:7"), (short) 3,
                "remote-v1", "f".repeat(64), 7, 1000)).thenReturn(List.of());
        assertUnavailable(noSources);
        verify(noSources.versions(), never()).visible(any(), any(), any());
        verify(noSources.mapper(), never()).insertScan(any());
    }

    @Test
    void concurrentMatchingRequestsSerializeAtAdmissionAndCreateOnlyOneTask() throws Exception {
        var fixture = fixture();
        var admission = new ReentrantLock();
        var bothStarted = new CountDownLatch(2);
        var inserts = new AtomicInteger();
        var stored = new AtomicReference<HealthScanRows.Task>();
        org.mockito.Mockito.doAnswer(call -> {
            admission.lock();
            return null;
        }).when(fixture.mapper()).acquireAdmissionLock();
        when(fixture.mapper().byRequestId(REQUEST)).thenAnswer(call -> {
            HealthScanRows.Task previous = stored.get();
            if (previous != null) {
                admission.unlock();
                return previous;
            }
            if (!bothStarted.await(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("concurrent requests did not start");
            }
            return null;
        });
        when(fixture.mapper().readableSources(9, List.of(9L), List.of("1:7"), (short) 3,
                "remote-v1", "f".repeat(64), 7, 1000)).thenReturn(List.of(SOURCE));
        when(fixture.versions().visible(any(PermissionService.PrincipalHandle.class), any(), any()))
                .thenReturn(Set.of(SOURCE));
        when(fixture.mapper().insertScan(any())).thenAnswer(call -> {
            var input = call.getArgument(0, HealthScanRows.NewScan.class);
            inserts.incrementAndGet();
            stored.set(task(input.scanId(), "QUEUED", false));
            return 1;
        });
        when(fixture.mapper().insertSources(any(UUID.class), org.mockito.ArgumentMatchers.eq(9L),
                org.mockito.ArgumentMatchers.eq(List.of(SOURCE)))).thenReturn(1);
        when(fixture.mapper().byId(any(UUID.class))).thenAnswer(call -> {
            HealthScanRows.Task created = stored.get();
            admission.unlock();
            return created;
        });
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> {
                bothStarted.countDown();
                return fixture.service().create(9, "session-token", REQUEST.toString());
            });
            var second = executor.submit(() -> {
                bothStarted.countDown();
                return fixture.service().create(9, "session-token", REQUEST.toString());
            });

            var receipts = List.of(first.get(3, TimeUnit.SECONDS), second.get(3, TimeUnit.SECONDS));
            assertThat(inserts.get()).isEqualTo(1);
            assertThat(receipts).extracting(HealthScanStatusVo::scanId).containsOnly(stored.get().scanId().toString());
            assertThat(receipts).extracting(HealthScanStatusVo::replayed).containsExactlyInAnyOrder(false, true);
        } finally {
            executor.shutdownNow();
        }
    }

    private static void assertConflict(Fixture fixture) {
        assertThatThrownBy(() -> fixture.service().create(9, "session-token", REQUEST.toString()))
                .isInstanceOf(HealthFailure.class)
                .extracting(error -> ((HealthFailure) error).status()).isEqualTo(409);
    }

    private static void assertUnavailable(Fixture fixture) {
        assertThatThrownBy(() -> fixture.service().create(9, "session-token", REQUEST.toString()))
                .isInstanceOf(HealthFailure.class)
                .extracting(error -> ((HealthFailure) error).status()).isEqualTo(503);
    }

    private static Fixture fixture() {
        var access = mock(HealthScanAccess.class);
        var handle = mock(PermissionService.PrincipalHandle.class);
        when(handle.userId()).thenReturn(7L);
        var scope = PermissionScope.of(7, (short) 3, List.of(9L), List.of("1:7"));
        when(access.require(9, "session-token")).thenReturn(new HealthScanAccess.Context(7, scope, 3));
        var readiness = mock(HealthScanReadiness.class);
        var plan = new HealthScanAdmissionPolicy.Plan("remote-v1", "f".repeat(64), 7, 0.82,
                1000, 10000, 20, 1000, 4, 2, 2, 300, 30);
        when(readiness.require(9)).thenReturn(plan);
        var mapper = mock(HealthScanMapper.class);
        org.mockito.Mockito.doNothing().when(mapper).acquireAdmissionLock();
        when(mapper.countActiveScans()).thenReturn(0L);
        when(mapper.activeBySpace(9)).thenReturn(null);
        var versions = mock(DocumentVersionAccessService.class);
        var properties = new HealthScanProperties("0.82", 1000, 10000, 20, 1000, 4, 2, 2, 300, 30);
        var permissions = mock(PermissionService.class);
        when(permissions.principalOf(7)).thenReturn(handle);
        var service = new HealthScanCommandService(access, readiness, mapper, properties, versions, permissions);
        return new Fixture(service, mapper, readiness, versions);
    }

    private static HealthScanRows.Task task(String state, boolean current) {
        return task(SCAN, state, current);
    }

    private static HealthScanRows.Task task(UUID scanId, String state, boolean current) {
        return taskFor(scanId, REQUEST, 7, 9, state, current);
    }

    private static HealthScanRows.Task taskFor(UUID requestId, long actor, long space, String state) {
        return taskFor(requestId, actor, space, state, false);
    }

    private static HealthScanRows.Task taskFor(UUID requestId, long actor, long space, String state, boolean current) {
        return taskFor(SCAN, requestId, actor, space, state, current);
    }

    private static HealthScanRows.Task taskFor(UUID scanId, UUID requestId, long actor, long space, String state,
                                               boolean current) {
        var now = OffsetDateTime.parse("2026-12-12T12:00:00+08:00");
        return new HealthScanRows.Task(scanId, requestId, actor, 3, space, "remote-v1", 7,
                "a".repeat(64), 0.82, 1000, 10000, 20, 1000, state, current,
                0, null, null, 0, now.plusMinutes(5), now, null, "SUCCEEDED".equals(state) ? now : null);
    }

    private record Fixture(HealthScanCommandService service, HealthScanMapper mapper,
                           HealthScanReadiness readiness, DocumentVersionAccessService versions) {
    }
}
