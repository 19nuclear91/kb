package com.zhishiku.kb.common.api;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.Flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 内存响应流验证共享内部传输的缓冲上限，不创建HTTP客户端或服务器。 */
class LimitedResponseBodyTest {
    @Test
    void exactLimitAcceptsAllBuffersWithoutLosingOrder() {
        var subscription = new Subscription();
        var body = new LimitedResponseBody(4);
        body.onSubscribe(subscription);
        body.onNext(List.of(ByteBuffer.wrap(new byte[]{1, 2}), ByteBuffer.wrap(new byte[]{3})));
        body.onNext(List.of(ByteBuffer.wrap(new byte[]{4})));
        body.onComplete();
        assertThat(body.getBody().toCompletableFuture().join()).containsExactly(1, 2, 3, 4);
        assertThat(subscription.cancelled).isFalse();
    }

    @Test
    void cumulativeLimitCancelsBeforeReturningAnyPartialPayload() {
        var subscription = new Subscription();
        var body = new LimitedResponseBody(3);
        body.onSubscribe(subscription);
        body.onNext(List.of(ByteBuffer.wrap(new byte[]{1, 2})));
        body.onNext(List.of(ByteBuffer.wrap(new byte[]{3, 4})));
        assertThat(subscription.cancelled).isTrue();
        assertThatThrownBy(() -> body.getBody().toCompletableFuture().join())
                .hasRootCauseMessage("内部响应过大");
    }

    @Test
    void dependencyErrorCannotExposeOriginalBodyOrCause() {
        var body = new LimitedResponseBody(10);
        body.onSubscribe(new Subscription());
        body.onError(new IllegalStateException("private provider body"));
        assertThatThrownBy(() -> body.getBody().toCompletableFuture().join())
                .hasRootCauseMessage("内部响应未确认")
                .satisfies(failure -> assertThat(failure.getCause().getCause()).isNull());
    }

    private static final class Subscription implements Flow.Subscription {
        private boolean cancelled;

        @Override
        public void request(long count) {
            // 测试直接投递内存缓冲，不启动任何外部读取。
        }

        @Override
        public void cancel() {
            cancelled = true;
        }
    }
}
