package com.zhishiku.kb.ai.service.impl.conflict;

import com.zhishiku.kb.ai.model.ConflictAnalysisModel;
import com.zhishiku.kb.ai.model.ConflictTransportLifetime;
import com.zhishiku.kb.ai.service.conflict.ConflictPermitClient;
import com.zhishiku.kb.ai.service.conflict.ConflictQuota;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictAnalysisStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import reactor.test.scheduler.VirtualTimeScheduler;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.times;

class ConflictInferenceTest {
    @Test
    void runsOnlyAfterPermitAndQuotaAndFinishesKnownUsageExactlyOnce() {
        var fixture = fixture(Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC),
                VirtualTimeScheduler.create(), run -> Mono.just(permitted()));
        var completed = outcome(ConflictAnalysisStatus.COMPLETED, null, ConflictUsageStatus.KNOWN, 140L, 20L);
        when(fixture.model.prepare(fixture.run)).thenReturn(mock(ConflictAnalysisModel.Plan.class));
        when(fixture.model.analyze(any())).thenReturn(Mono.just(completed));

        ConflictProtocol.Outcome result = fixture.inference.run(fixture.run).block();

        assertThat(result).isEqualTo(completed);
        verify(fixture.quota).reserve(fixture.run);
        verify(fixture.lease).finish(completed);
        assertThat(fixture.inference.activeExecutions()).isZero();
    }

    @Test
    void rejectedInitialPermitDoesNotCallModelAndReleasesReservationAsNotInvoked() {
        var fixture = fixture(Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC),
                VirtualTimeScheduler.create(), run -> Mono.just(denied()));
        when(fixture.model.prepare(fixture.run)).thenReturn(mock(ConflictAnalysisModel.Plan.class));

        var result = fixture.inference.run(fixture.run).block();

        assertThat(result.status()).isEqualTo(ConflictAnalysisStatus.FAILED);
        assertThat(result.failureCode()).isEqualTo("SOURCE_CHANGED_DURING_EXECUTION");
        assertThat(result.usageStatus()).isEqualTo(ConflictUsageStatus.NOT_INVOKED);
        verify(fixture.model, never()).analyze(any());
        verify(fixture.lease).finish(argThat(value -> value.usageStatus() == ConflictUsageStatus.NOT_INVOKED));
    }

    @Test
    void cancellationStopsTheOriginalGenerationAndUnknownUsageReservesItsBudget() {
        var fixture = fixture(Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC),
                VirtualTimeScheduler.create(), run -> Mono.just(permitted()));
        when(fixture.model.prepare(fixture.run)).thenReturn(mock(ConflictAnalysisModel.Plan.class));
        when(fixture.model.analyze(any())).thenReturn(Mono.never());

        StepVerifier.create(fixture.inference.run(fixture.run))
                .then(() -> assertThat(fixture.inference.stop(new ConflictProtocol.Stop(fixture.run.executionId(), 2)))
                        .isFalse())
                .then(() -> assertThat(fixture.inference.stop(new ConflictProtocol.Stop(fixture.run.executionId(), 1)))
                        .isTrue())
                .assertNext(outcome -> {
                    assertThat(outcome.status()).isEqualTo(ConflictAnalysisStatus.CANCELLED);
                    assertThat(outcome.usageStatus()).isEqualTo(ConflictUsageStatus.UNKNOWN);
                    assertThat(outcome.promptTokens()).isNull();
                }).verifyComplete();

        verify(fixture.lease).finish(argThat(value -> value.usageStatus() == ConflictUsageStatus.UNKNOWN));
    }

    @Test
    void sourcePermitRevocationCancelsTheModelAndUsesTheBoundedPollInterval() {
        var clock = Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC);
        var scheduler = VirtualTimeScheduler.create();
        var permits = new AtomicInteger();
        var fixture = fixture(clock, scheduler, run -> Mono.just(
                permits.incrementAndGet() == 1 ? permitted() : denied()));
        when(fixture.model.prepare(fixture.run)).thenReturn(mock(ConflictAnalysisModel.Plan.class));
        when(fixture.model.analyze(any())).thenReturn(Mono.never());

        StepVerifier.withVirtualTime(() -> fixture.inference.run(fixture.run), () -> scheduler, 1)
                .expectSubscription()
                .thenAwait(Duration.ofMillis(250))
                .assertNext(outcome -> {
                    assertThat(outcome.status()).isEqualTo(ConflictAnalysisStatus.FAILED);
                    assertThat(outcome.failureCode()).isEqualTo("SOURCE_CHANGED_DURING_EXECUTION");
                    assertThat(outcome.usageStatus()).isEqualTo(ConflictUsageStatus.UNKNOWN);
                }).verifyComplete();

        assertThat(permits.get()).isGreaterThanOrEqualTo(2);
        verify(fixture.lease).finish(argThat(value -> value.usageStatus() == ConflictUsageStatus.UNKNOWN));
    }

    @Test
    void deadlineExpiresWithoutRestartingOrCallingTheModelTwice() {
        var scheduler = VirtualTimeScheduler.create();
        Clock clock = Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC);
        var fixture = fixture(clock, scheduler, run -> Mono.just(permitted()), Duration.ofSeconds(1));
        when(fixture.model.prepare(fixture.run)).thenReturn(mock(ConflictAnalysisModel.Plan.class));
        when(fixture.model.analyze(any())).thenReturn(Mono.never());

        StepVerifier.withVirtualTime(() -> fixture.inference.run(fixture.run), () -> scheduler, 1)
                .expectSubscription().thenAwait(Duration.ofSeconds(1))
                .assertNext(outcome -> {
                    assertThat(outcome.status()).isEqualTo(ConflictAnalysisStatus.FAILED);
                    assertThat(outcome.failureCode()).isEqualTo("TIMEOUT");
                }).verifyComplete();

        verify(fixture.model).analyze(any());
        verify(fixture.lease).finish(argThat(value -> value.usageStatus() == ConflictUsageStatus.UNKNOWN));
    }

    @Test
    void quotaOrAiCapacityFailureNeverCallsThePermitOrModel() {
        var fixture = fixture(Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC),
                VirtualTimeScheduler.create(), run -> Mono.just(permitted()));
        when(fixture.model.prepare(fixture.run)).thenReturn(mock(ConflictAnalysisModel.Plan.class));
        when(fixture.quota.reserve(fixture.run)).thenReturn(null);

        var result = fixture.inference.run(fixture.run).block();

        assertThat(result.status()).isEqualTo(ConflictAnalysisStatus.UNAVAILABLE);
        assertThat(result.failureCode()).isEqualTo("BUDGET_UNAVAILABLE");
        verifyNoInteractions(fixture.lease);
        verify(fixture.model, never()).analyze(any());
    }

    @Test
    void deliveryPermitRevocationDiscardsResultAndPreservesConfirmedUsage() {
        var permits = new AtomicInteger();
        var fixture = fixture(Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC),
                VirtualTimeScheduler.create(), run -> Mono.just(permits.incrementAndGet() == 1 ? permitted() : denied()));
        when(fixture.model.analyze(any())).thenReturn(Mono.just(
                outcome(ConflictAnalysisStatus.COMPLETED, null, ConflictUsageStatus.KNOWN, 18000L, 200L)));

        var result = fixture.inference.run(fixture.run).block();

        assertThat(result.failureCode()).isEqualTo("SOURCE_CHANGED_DURING_EXECUTION");
        assertThat(result.result()).isNull();
        assertThat(result.promptTokens()).isEqualTo(18000L);
        assertThat(permits).hasValue(2);
        verify(fixture.lease).finish(argThat(value -> value.promptTokens() == 18000 && value.completionTokens() == 200));
    }

    @Test
    void initialPermitTimeoutDoesNotStartModelOrFabricateUnknownUsage() {
        var scheduler = VirtualTimeScheduler.create();
        var fixture = fixture(Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC),
                scheduler, run -> Mono.never());
        StepVerifier.withVirtualTime(() -> fixture.inference.run(fixture.run), () -> scheduler, 1)
                .thenAwait(Duration.ofMillis(250)).assertNext(result -> {
                    assertThat(result.failureCode()).isEqualTo("DEPENDENCY_UNAVAILABLE");
                    assertThat(result.usageStatus()).isEqualTo(ConflictUsageStatus.NOT_INVOKED);
                }).verifyComplete();
        verify(fixture.model, never()).analyze(any());
        verify(fixture.lease).finish(argThat(value -> value.usageStatus() == ConflictUsageStatus.NOT_INVOKED));
    }

    @Test
    void expiredWhileAcquiringQuotaDoesNotInvokeModelAndReturnsOriginalLease() {
        var clock = mock(Clock.class);
        var now = Instant.parse("2026-11-30T12:00:00Z");
        when(clock.instant()).thenReturn(now);
        var fixture = fixture(clock, VirtualTimeScheduler.create(), run -> Mono.just(permitted()));
        when(fixture.quota.reserve(fixture.run)).thenAnswer(call -> {
            when(clock.instant()).thenReturn(now.plusSeconds(61));
            return fixture.lease;
        });
        var result = fixture.inference.run(fixture.run).block();
        assertThat(result.failureCode()).isEqualTo("TIMEOUT");
        verify(fixture.model, never()).analyze(any());
        verify(fixture.lease).finish(argThat(value -> value.usageStatus() == ConflictUsageStatus.NOT_INVOKED));
    }

    @Test
    void timeoutKeepsCapacityAndQuotaUntilConnectionActuallyCloses() {
        var scheduler = VirtualTimeScheduler.create();
        var fixture = fixture(Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC),
                scheduler, run -> Mono.just(permitted()), Duration.ofSeconds(1));
        var connectionClosed = new CompletableFuture<Void>();
        when(fixture.model.analyze(any())).thenReturn(Mono.deferContextual(context -> {
            assertThat(context.<ConflictTransportLifetime>get(ConflictTransportLifetime.class).track(connectionClosed)).isTrue();
            return Mono.never();
        }));
        var other = new ConflictProtocol.Run(UUID.randomUUID(), 1, 22, fixture.run.deadline(), 1200, 2048, 4 * 1024 * 1024, null, null);
        StepVerifier.withVirtualTime(() -> fixture.inference.run(fixture.run), () -> scheduler, 1)
                .thenAwait(Duration.ofSeconds(1)).then(() -> {
                    assertThat(fixture.inference.activeExecutions()).isEqualTo(1);
                    assertThat(fixture.inference.run(other).block().failureCode()).isEqualTo("MODEL_UNAVAILABLE");
                    verify(fixture.lease, never()).finish(any());
                    connectionClosed.complete(null);
                }).assertNext(result -> assertThat(result.failureCode()).isEqualTo("TIMEOUT")).verifyComplete();
        assertThat(fixture.inference.activeExecutions()).isZero();
        verify(fixture.model).analyze(any());
        verify(fixture.lease).finish(argThat(value -> value.usageStatus() == ConflictUsageStatus.UNKNOWN));
    }

    @Test
    void callerDisconnectStopsGenerationButWaitsForUnderlyingExit() {
        var fixture = fixture(Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC),
                VirtualTimeScheduler.create(), run -> Mono.just(permitted()));
        var connectionClosed = new CompletableFuture<Void>();
        when(fixture.model.analyze(any())).thenReturn(Mono.deferContextual(context -> {
            context.<ConflictTransportLifetime>get(ConflictTransportLifetime.class).track(connectionClosed);
            return Mono.never();
        }));
        var waiting = fixture.inference.run(fixture.run).subscribe();
        waiting.dispose();
        assertThat(fixture.inference.activeExecutions()).isEqualTo(1);
        verify(fixture.lease, never()).finish(any());
        connectionClosed.complete(null);
        assertThat(fixture.inference.activeExecutions()).isZero();
        verify(fixture.lease).finish(argThat(value -> value.usageStatus() == ConflictUsageStatus.UNKNOWN));
    }

    @Test
    void shutdownStopsActiveExecutionAndRejectsFurtherWork() {
        var fixture = fixture(Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC),
                VirtualTimeScheduler.create(), run -> Mono.just(permitted()));
        when(fixture.model.analyze(any())).thenReturn(Mono.never());
        StepVerifier.create(fixture.inference.run(fixture.run)).then(fixture.inference::close)
                .assertNext(result -> assertThat(result.status()).isEqualTo(ConflictAnalysisStatus.CANCELLED))
                .verifyComplete();
        assertThat(fixture.inference.run(fixture.run).block().failureCode()).isEqualTo("MODEL_UNAVAILABLE");
        verify(fixture.quota, times(1)).reserve(any());
    }

    @Test
    void cancellationRetainsFinalUsageAlreadyReceivedBeforeStreamCompletion() {
        var fixture = fixture(Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC),
                VirtualTimeScheduler.create(), run -> Mono.just(permitted()));
        var plan = mock(ConflictAnalysisModel.Plan.class);
        when(fixture.model.prepare(any())).thenReturn(plan);
        when(plan.observedUsage()).thenReturn(outcome(ConflictAnalysisStatus.FAILED, "TIMEOUT", ConflictUsageStatus.KNOWN, 800L, 100L));
        when(fixture.model.analyze(plan)).thenReturn(Mono.never());
        StepVerifier.create(fixture.inference.run(fixture.run))
                .then(() -> fixture.inference.stop(new ConflictProtocol.Stop(fixture.run.executionId(), 1)))
                .assertNext(result -> {
                    assertThat(result.status()).isEqualTo(ConflictAnalysisStatus.CANCELLED);
                    assertThat(result.usageStatus()).isEqualTo(ConflictUsageStatus.KNOWN);
                    assertThat(result.promptTokens()).isEqualTo(800L);
                }).verifyComplete();
        verify(fixture.lease).finish(argThat(value -> value.promptTokens() == 800 && value.completionTokens() == 100));
    }

    private static Fixture fixture(Clock clock, VirtualTimeScheduler scheduler, ConflictPermitClient permits) {
        return fixture(clock, scheduler, permits, Duration.ofSeconds(60));
    }

    private static Fixture fixture(Clock clock, VirtualTimeScheduler scheduler, ConflictPermitClient permits,
                                   Duration duration) {
        var model = mock(ConflictAnalysisModel.class);
        when(model.prepare(any())).thenReturn(mock(ConflictAnalysisModel.Plan.class));
        var lease = mock(ConflictQuota.Lease.class);
        when(lease.reservationTokens()).thenReturn(1200L);
        when(lease.renew()).thenReturn(true);
        when(lease.finish(any())).thenReturn(true);
        var quota = mock(ConflictQuota.class);
        when(quota.reserve(any())).thenReturn(lease);
        var beans = new StaticListableBeanFactory();
        beans.addBean("conflictModel", model);
        var inference = new ConflictInference(beans.getBeanProvider(ConflictAnalysisModel.class), quota, permits,
                250, 1, clock, scheduler, reactor.core.scheduler.Schedulers.immediate());
        var run = new ConflictProtocol.Run(UUID.randomUUID(), 1, 22, clock.instant().plus(duration), 1200,
                2048, 4 * 1024 * 1024, null, null);
        return new Fixture(inference, run, model, quota, lease);
    }

    private static ConflictProtocol.PermitResult permitted() {
        return new ConflictProtocol.PermitResult(true, null, Instant.parse("2026-11-30T12:00:00Z"));
    }

    private static ConflictProtocol.PermitResult denied() {
        return new ConflictProtocol.PermitResult(false, "SOURCE_CHANGED_DURING_EXECUTION",
                Instant.parse("2026-11-30T12:00:00Z"));
    }

    private static ConflictProtocol.Outcome outcome(ConflictAnalysisStatus status, String code,
                                                    ConflictUsageStatus usage, Long prompt, Long completion) {
        return new ConflictProtocol.Outcome(status, code, usage, prompt, completion, null);
    }

    private record Fixture(
            ConflictInference inference,
            ConflictProtocol.Run run,
            ConflictAnalysisModel model,
            ConflictQuota quota,
            ConflictQuota.Lease lease
    ) {
    }
}
