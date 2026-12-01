package com.zhishiku.kb.ai.model;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;
import reactor.netty.ConnectionObserver;
import reactor.util.context.Context;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConflictTransportLifetimeTest {
    @Test
    void actualChannelCloseAndReentrantSettlementReleaseExactlyOnce() {
        var released = new AtomicInteger();
        var lifetime = new ConflictTransportLifetime(released::incrementAndGet);
        var observer = mock(ConnectionObserver.class);
        when(observer.currentContext()).thenReturn(Context.of(ConflictTransportLifetime.class, lifetime));
        var channel = new EmbeddedChannel();
        try {
            OpenAiChatTransport.trackConflictConnection(observer, channel);
            lifetime.seal().thenRun(lifetime::finish);
            assertThat(released).hasValue(0);
            channel.close();
            assertThat(released).hasValue(1);
            lifetime.finish();
            assertThat(released).hasValue(1);
            assertThat(lifetime.track(new CompletableFuture<>())).isFalse();
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    @Test
    void connectionInitializedAfterStopCannotSendMaterials() {
        var lifetime = new ConflictTransportLifetime(() -> { });
        lifetime.finish();
        var observer = mock(ConnectionObserver.class);
        when(observer.currentContext()).thenReturn(Context.of(ConflictTransportLifetime.class, lifetime));
        var channel = new EmbeddedChannel();
        try {
            assertThatThrownBy(() -> OpenAiChatTransport.trackConflictConnection(observer, channel))
                    .isInstanceOf(ChatModelFailure.class);
            assertThat(channel.isOpen()).isFalse();
        } finally {
            channel.finishAndReleaseAll();
        }
    }
}
