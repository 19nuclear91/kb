package com.zhishiku.kb.ai.model;

import com.zhishiku.kb.ai.telemetry.ModelTelemetry;
import com.zhishiku.kb.ai.chat.RetrievalClient;
import com.zhishiku.kb.ai.evaluation.CaptureSession;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import io.micrometer.observation.ObservationRegistry;
import io.netty.channel.ChannelOption;
import org.reactivestreams.Subscription;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;
import reactor.netty.http.client.HttpClient;
import reactor.util.context.ContextView;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** 每次返回流仅允许消费一次，任何错误均不重试生成。 */
public class OpenAiChatTransport {
    private final WebClient client;
    private final OpenAiSseDecoder decoder;
    private final URI endpoint;
    private final String apiKey;
    private final int responseLimit;
    private final Duration idleTimeout;
    private final Duration totalTimeout;
    private final ModelTelemetry telemetry;

    public OpenAiChatTransport(ChatModelProperties properties, int totalSeconds,
                               WebClient client, OpenAiSseDecoder decoder) {
        this(properties, totalSeconds, client, decoder, ModelTelemetry.NOOP);
    }

    public OpenAiChatTransport(ChatModelProperties properties, int totalSeconds,
                               WebClient client, OpenAiSseDecoder decoder, ModelTelemetry telemetry) {
        this.client = client.mutate().defaultHeaders(headers -> headers.clear())
                .defaultCookies(cookies -> cookies.clear()).filters(filters -> filters.clear())
                .observationRegistry(ObservationRegistry.NOOP)
                .filter((request, next) -> next.exchange(request)
                .map(OpenAiChatTransport::singleUseBody)).build();
        this.decoder = decoder;
        this.telemetry = telemetry;
        endpoint = properties.endpoint();
        apiKey = properties.getApiKey();
        responseLimit = properties.getMaxResponseBytes();
        idleTimeout = Duration.ofMillis(properties.getIdleTimeoutMs());
        totalTimeout = Duration.ofSeconds(totalSeconds);
    }

    public static WebClient isolatedClient(ChatModelProperties properties) {
        return isolatedClient(properties, HttpClient.create());
    }

    static WebClient conflictClient(ChatModelProperties properties) {
        var dedicated = HttpClient.newConnection().keepAlive(false)
                .doOnChannelInit((observer, channel, remote) -> trackConflictConnection(observer, channel));
        return isolatedClient(properties, dedicated);
    }

    static void trackConflictConnection(reactor.netty.ConnectionObserver observer, io.netty.channel.Channel channel) {
        ConflictTransportLifetime lifetime = observer.currentContext().get(ConflictTransportLifetime.class);
        var closed = new java.util.concurrent.CompletableFuture<Void>();
        channel.closeFuture().addListener(ignored -> closed.complete(null));
        if (!lifetime.track(closed)) {
            channel.close();
            throw new ChatModelFailure(ChatModelFailure.Kind.TIMEOUT);
        }
    }

    private static WebClient isolatedClient(ChatModelProperties properties, HttpClient base) {
        HttpClient http = base.followRedirect(false).disableRetry(true).wiretap(false)
                .compress(true).option(ChannelOption.CONNECT_TIMEOUT_MILLIS, properties.getConnectTimeoutMs());
        return WebClient.builder().clientConnector(new ReactorClientHttpConnector(http)).build();
    }

    public Flux<ModelEvent> stream(PreparedChatRequest prepared) {
        var subscribed = new AtomicBoolean();
        return Flux.defer(() -> {
            if (!subscribed.compareAndSet(false, true)) {
                return Flux.error(new ChatModelFailure(ChatModelFailure.Kind.ALREADY_SUBSCRIBED));
            }
            return telemetry.observe(() -> Flux.deferContextual(context -> call(prepared, context)));
        }).onErrorMap(error -> {
            if (error instanceof ChatModelFailure) {
                return error;
            }
            return new ChatModelFailure(error instanceof TimeoutException ? ChatModelFailure.Kind.TIMEOUT
                    : ChatModelFailure.Kind.CONNECT_FAILED);
        });
    }

    private Flux<ModelEvent> call(PreparedChatRequest prepared, ContextView context) {
        Scheduler clock = Schedulers.parallel();
        long deadline = clock.now(TimeUnit.MILLISECONDS) + totalTimeout.toMillis();
        byte[] bytes = prepared.encode();
        boolean conflict = ConflictProtocol.FORMAT_IDENTITY.equals(prepared.formatVersion());
        boolean structured = conflict || MetadataSuggestionModel.FORMAT.equals(prepared.formatVersion());
        int limit = conflict ? Math.min(responseLimit, Math.min(ConflictProtocol.MATERIAL_LIMIT_BYTES,
                context.getOrDefault(ConflictAnalysisModel.RESPONSE_LIMIT_KEY, ConflictProtocol.MATERIAL_LIMIT_BYTES))) : responseLimit;
        CaptureSession capture = structured ? null : CaptureSession.current(context);
        if (capture != null && context.hasKey(CaptureSession.MATERIALS_KEY)) {
            List<RetrievalClient.Citation> materials = context.get(CaptureSession.MATERIALS_KEY);
            capture.input(prepared, materials, bytes);
        }
        Flux<ModelEvent> response = client.post().uri(endpoint).headers(headers -> {
                    headers.clear();
                    headers.setBearerAuth(apiKey);
                    headers.setContentType(MediaType.APPLICATION_JSON);
                    headers.setAccept(List.of(MediaType.TEXT_EVENT_STREAM));
                }).cookies(cookies -> cookies.clear()).bodyValue(bytes)
                .exchangeToFlux(responseMessage -> readResponse(responseMessage, structured, limit))
                // 每次活动只重置空闲期限，总期限固定；timeout 同时取消实际上游订阅。
                .timeout(nextTimeout(clock, deadline), event -> nextTimeout(clock, deadline))
                .filter(event -> event instanceof ModelEvent.Delta || event instanceof ModelEvent.FinalUsage);
        if (capture == null) {
            return response;
        }
        return response.doOnSubscribe(subscription -> capture.subscribed())
                .doOnNext(capture::event).doOnComplete(capture::modelCompleted)
                .doOnError(failure -> capture.modelFailed(false)).doOnCancel(() -> capture.modelFailed(true));
    }

    private Mono<Long> nextTimeout(Scheduler clock, long deadline) {
        long remaining = Math.max(0, deadline - clock.now(TimeUnit.MILLISECONDS));
        return Mono.delay(Duration.ofMillis(Math.min(idleTimeout.toMillis(), remaining)), clock);
    }

    private Flux<ModelEvent> readResponse(ClientResponse response, boolean structured, int limit) {
        if (response.statusCode().value() != 200) {
            abortBody(response);
            return Flux.error(new ChatModelFailure(ChatModelFailure.Kind.HTTP_REJECTED));
        }
        try {
            MediaType type = response.headers().contentType().orElse(null);
            if (type == null || !MediaType.TEXT_EVENT_STREAM.equalsTypeAndSubtype(type)
                    || (type.getCharset() != null && !StandardCharsets.UTF_8.equals(type.getCharset()))) {
                abortBody(response);
                return Flux.error(new ChatModelFailure(ChatModelFailure.Kind.PROTOCOL_INVALID));
            }
        } catch (RuntimeException error) {
            abortBody(response);
            return Flux.error(new ChatModelFailure(ChatModelFailure.Kind.PROTOCOL_INVALID));
        }
        var received = new AtomicLong();
        Flux<DataBuffer> body = response.bodyToFlux(DataBuffer.class).<DataBuffer>handle((buffer, sink) -> {
            if (received.addAndGet(buffer.readableByteCount()) > limit) {
                DataBufferUtils.release(buffer);
                sink.error(new ChatModelFailure(ChatModelFailure.Kind.PAYLOAD_LIMIT));
            } else {
                sink.next(buffer);
            }
        }).doOnDiscard(DataBuffer.class, DataBufferUtils::release);
        return structured ? decoder.decode(body, true) : decoder.decode(body);
    }

    private static ClientResponse singleUseBody(ClientResponse response) {
        var consumed = new AtomicBoolean();
        return response.mutate().body(body -> Flux.defer(() -> consumed.compareAndSet(false, true)
                ? body : Flux.empty()).doOnDiscard(DataBuffer.class, DataBufferUtils::release)).build();
    }

    private static void abortBody(ClientResponse response) {
        response.bodyToFlux(DataBuffer.class).subscribe(new BaseSubscriber<>() {
            @Override
            protected void hookOnSubscribe(Subscription subscription) {
                cancel();
            }

            @Override
            protected void hookOnNext(DataBuffer buffer) {
                DataBufferUtils.release(buffer);
            }

            @Override
            protected void hookOnError(Throwable error) {
                // 取消错误正文的清理不打印远程内容，也不创建第二个生成请求。
            }
        });
    }
}
