package com.zhishiku.kb.ai.service.impl.conflict;

import com.zhishiku.kb.ai.chat.AiProperties;
import com.zhishiku.kb.ai.config.KnowledgeConflictProperties;
import com.zhishiku.kb.ai.model.ChatModelFailure;
import com.zhishiku.kb.ai.model.ConflictAnalysisModel;
import com.zhishiku.kb.ai.model.ConflictTransportLifetime;
import com.zhishiku.kb.ai.service.conflict.ConflictPermitClient;
import com.zhishiku.kb.ai.service.conflict.ConflictQuota;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictAnalysisStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** 每对只生成一次；许可、截止和取消终止交付，连接与额度实际收尾后归还容量。 */
@Service
@ConditionalOnProperty(prefix = "kb.document-conflict", name = "enabled", havingValue = "true")
public class ConflictInference {
    private final ObjectProvider<ConflictAnalysisModel> models;
    private final ConflictQuota quota;
    private final ConflictPermitClient permits;
    private final long permitPollMillis;
    private final Clock clock;
    private final Scheduler scheduler;
    private final Scheduler quotaScheduler;
    private final ConcurrentMap<ExecutionKey, Sinks.Empty<Void>> active = new ConcurrentHashMap<>();
    private final Semaphore capacity;
    private volatile boolean closed;

    @Autowired
    public ConflictInference(ObjectProvider<ConflictAnalysisModel> models, ConflictQuota quota,
                             ConflictPermitClient permits, AiProperties ai, KnowledgeConflictProperties properties) {
        this(models, quota, permits, properties.getPermitPollIntervalMs(), ai.maxConcurrent(), Clock.systemUTC(),
                Schedulers.parallel(), Schedulers.boundedElastic());
    }

    ConflictInference(ObjectProvider<ConflictAnalysisModel> models, ConflictQuota quota,
                      ConflictPermitClient permits, long permitPollMillis, int aiConcurrency,
                      Clock clock, Scheduler scheduler, Scheduler quotaScheduler) {
        if (permitPollMillis < 250 || permitPollMillis > 2000 || aiConcurrency < 1 || aiConcurrency > 8) {
            throw new IllegalArgumentException("冲突检查 AI 执行配置无效");
        }
        this.models = models;
        this.quota = quota;
        this.permits = permits;
        this.permitPollMillis = permitPollMillis;
        this.clock = clock;
        this.scheduler = scheduler;
        this.quotaScheduler = quotaScheduler;
        capacity = new Semaphore(aiConcurrency);
    }

    public Mono<ConflictProtocol.Outcome> run(ConflictProtocol.Run run) {
        return Mono.defer(() -> {
            if (run == null || run.executionId() == null || run.generation() <= 0 || run.deadline() == null) {
                return Mono.just(failure("DEPENDENCY_UNAVAILABLE", false, null));
            }
            var model = models.getIfAvailable();
            if (model == null || closed) {
                return Mono.just(unavailable("MODEL_UNAVAILABLE"));
            }
            var key = new ExecutionKey(run.executionId(), run.generation());
            var stopped = Sinks.<Void>empty();
            if (!capacity.tryAcquire()) {
                return Mono.just(unavailable("MODEL_UNAVAILABLE"));
            }
            if (active.putIfAbsent(key, stopped) != null) {
                capacity.release();
                return Mono.just(unavailable("MODEL_UNAVAILABLE"));
            }
            var lifetime = new ConflictTransportLifetime(() -> {
                active.remove(key, stopped);
                capacity.release();
            });
            if (closed) {
                stopped.tryEmitEmpty();
            }
            // cache 使客户端断开后已开始的额度操作仍能收尾；外部取消仅发送停止信号。
            return Mono.defer(() -> prepareAndRun(run, model, stopped, lifetime))
                    .contextWrite(context -> context.put(ConflictTransportLifetime.class, lifetime))
                    .onErrorReturn(failure("DEPENDENCY_UNAVAILABLE", false, null))
                    .doOnTerminate(lifetime::finish).cache().doOnCancel(stopped::tryEmitEmpty);
        });
    }

    private Mono<ConflictProtocol.Outcome> prepareAndRun(ConflictProtocol.Run run, ConflictAnalysisModel model,
                                                         Sinks.Empty<Void> stopped, ConflictTransportLifetime lifetime) {
        ConflictAnalysisModel.Plan plan;
        try {
            plan = model.prepare(run);
        } catch (ChatModelFailure rejected) {
            return Mono.just(unavailable(reason(rejected)));
        }
        if (!clock.instant().isBefore(run.deadline())) {
            return Mono.just(failure("TIMEOUT", false, null));
        }
        return Mono.fromCallable(() -> quota.reserve(run)).subscribeOn(quotaScheduler)
                .flatMap(lease -> execute(run, model, plan, lease, stopped, lifetime)
                        .flatMap(outcome -> Mono.fromCompletionStage(lifetime.seal())
                                .then(Mono.fromCallable(() -> lease.finish(outcome))
                                        .subscribeOn(quotaScheduler).onErrorReturn(false)).thenReturn(outcome)))
                .switchIfEmpty(Mono.just(unavailable("BUDGET_UNAVAILABLE")));
    }

    public boolean stop(ConflictProtocol.Stop stop) {
        if (stop == null) {
            return false;
        }
        var signal = active.get(new ExecutionKey(stop.executionId(), stop.generation()));
        return signal != null && signal.tryEmitEmpty().isSuccess();
    }

    public int activeExecutions() {
        return active.size();
    }

    @PreDestroy
    public void close() {
        closed = true;
        active.values().forEach(Sinks.Empty::tryEmitEmpty);
    }

    private Mono<ConflictProtocol.Outcome> execute(ConflictProtocol.Run run, ConflictAnalysisModel model,
                                                    ConflictAnalysisModel.Plan plan, ConflictQuota.Lease lease,
                                                    Sinks.Empty<Void> stopped, ConflictTransportLifetime lifetime) {
        if (lease.reservationTokens() != run.reservationTokens()) {
            return Mono.just(unavailable("BUDGET_UNAVAILABLE"));
        }
        var invoked = new AtomicBoolean();
        var known = new AtomicReference<ConflictProtocol.Outcome>();
        Mono<ConflictProtocol.Outcome> analysis = permission(run).flatMap(code -> {
            if (!code.isEmpty() || !clock.instant().isBefore(run.deadline())) {
                return Mono.just(failure(code.isEmpty() ? "TIMEOUT" : code, false, null));
            }
            var loss = permissionLoss(run, lease, lifetime).map(reason -> failure(reason, invoked.get(), observed(known, plan)));
            var result = Mono.defer(() -> {
                invoked.set(true);
                return model.analyze(plan);
            }).flatMap(outcome -> {
                known.set(outcome);
                if (outcome.status() != ConflictAnalysisStatus.COMPLETED) {
                    return Mono.just(outcome);
                }
                return permission(run).map(reason -> reason.isEmpty() ? outcome : failure(reason, true, outcome));
            });
            return Mono.firstWithSignal(loss, result);
        });
        var cancellation = stopped.asMono().then(Mono.fromSupplier(() -> failure("CANCELLED", invoked.get(), observed(known, plan))));
        return Mono.firstWithSignal(cancellation, analysis).timeout(remaining(run), scheduler)
                .onErrorResume(error -> Mono.just(failure(error instanceof java.util.concurrent.TimeoutException
                        ? "TIMEOUT" : "DEPENDENCY_UNAVAILABLE", invoked.get(), observed(known, plan))));
    }

    private static ConflictProtocol.Outcome observed(AtomicReference<ConflictProtocol.Outcome> outcome, ConflictAnalysisModel.Plan plan) {
        return outcome.get() == null ? plan.observedUsage() : outcome.get();
    }

    private Mono<String> permission(ConflictProtocol.Run run) {
        return Mono.defer(() -> permits.check(new ConflictProtocol.PermitCheck(run.executionId(), run.generation())))
                .timeout(Duration.ofMillis(permitPollMillis / 2), scheduler)
                .map(result -> {
                    if (!clock.instant().isBefore(run.deadline())) {
                        return "TIMEOUT";
                    }
                    if (result.permitted() && result.checkedAt() != null && result.safeReason() == null) {
                        return "";
                    }
                    return switch (result.safeReason() == null ? "" : result.safeReason()) {
                        case "TIMEOUT" -> "TIMEOUT";
                        case "DEPENDENCY_UNAVAILABLE" -> "DEPENDENCY_UNAVAILABLE";
                        default -> "SOURCE_CHANGED_DURING_EXECUTION";
                    };
                }).defaultIfEmpty("DEPENDENCY_UNAVAILABLE").onErrorReturn("DEPENDENCY_UNAVAILABLE");
    }

    private Mono<String> permissionLoss(ConflictProtocol.Run run, ConflictQuota.Lease lease,
                                         ConflictTransportLifetime lifetime) {
        return Flux.interval(Duration.ofMillis(permitPollMillis), scheduler).onBackpressureDrop()
                .concatMap(ignored -> permission(run).flatMap(code -> {
                    if (!code.isEmpty()) {
                        return Mono.just(code);
                    }
                    return work(lease::renew, lifetime).timeout(Duration.ofMillis(permitPollMillis / 2), scheduler)
                            .flatMap(renewed -> renewed ? Mono.<String>empty() : Mono.just("DEPENDENCY_UNAVAILABLE"));
                }).onErrorReturn("DEPENDENCY_UNAVAILABLE"), 0).next();
    }

    private <T> Mono<T> work(Supplier<T> operation, ConflictTransportLifetime lifetime) {
        return Mono.defer(() -> {
            var exited = new CompletableFuture<Void>();
            if (!lifetime.track(exited)) {
                return Mono.error(new IllegalStateException("执行已终结"));
            }
            return Mono.fromSupplier(operation).subscribeOn(quotaScheduler)
                    .doOnTerminate(() -> exited.complete(null)).cache();
        });
    }

    private Duration remaining(ConflictProtocol.Run run) {
        var remaining = Duration.between(clock.instant(), run.deadline());
        return remaining.isNegative() || remaining.isZero() ? Duration.ofNanos(1) : remaining;
    }

    private static ConflictProtocol.Outcome failure(String code, boolean invoked, ConflictProtocol.Outcome known) {
        var status = "CANCELLED".equals(code) ? ConflictAnalysisStatus.CANCELLED : ConflictAnalysisStatus.FAILED;
        return new ConflictProtocol.Outcome(status, code, known != null ? known.usageStatus()
                : invoked ? ConflictUsageStatus.UNKNOWN : ConflictUsageStatus.NOT_INVOKED,
                known == null ? null : known.promptTokens(), known == null ? null : known.completionTokens(), null);
    }

    private static ConflictProtocol.Outcome unavailable(String code) {
        return new ConflictProtocol.Outcome(ConflictAnalysisStatus.UNAVAILABLE, code,
                ConflictUsageStatus.NOT_INVOKED, null, null, null);
    }

    private static String reason(ChatModelFailure failure) {
        return switch (failure.kind()) {
            case BUDGET_UNAVAILABLE -> "BUDGET_UNAVAILABLE";
            case PAYLOAD_LIMIT -> "INPUT_TOO_LARGE";
            default -> "MODEL_UNAVAILABLE";
        };
    }

    private record ExecutionKey(
            UUID executionId,
            long generation
    ) {
    }
}
