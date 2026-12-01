package com.zhishiku.kb.common.api;

import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/** 内部 HTTP 调用在缓冲前限制响应字节数，不传播上游诊断。 */
public final class LimitedResponseBody implements HttpResponse.BodySubscriber<byte[]> {
    private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
    private final int limit;
    private long received;
    private Flow.Subscription subscription;

    public LimitedResponseBody(int limit) {
        this.limit = limit;
    }

    @Override
    public CompletionStage<byte[]> getBody() {
        return delegate.getBody();
    }

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
        this.subscription = subscription;
        delegate.onSubscribe(subscription);
    }

    @Override
    public void onNext(List<ByteBuffer> buffers) {
        for (var buffer : buffers) {
            received += buffer.remaining();
        }
        if (received > limit) {
            subscription.cancel();
            delegate.onError(new IllegalStateException("内部响应过大"));
            return;
        }
        delegate.onNext(buffers);
    }

    @Override
    public void onError(Throwable failure) {
        delegate.onError(new IllegalStateException("内部响应未确认"));
    }

    @Override
    public void onComplete() {
        delegate.onComplete();
    }
}
