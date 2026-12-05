package com.zhishiku.kb.app.config;

import com.zhishiku.kb.common.conversation.ConversationSettings;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TopicConfigurationTest {
    @Test
    void topicCannotEnableWithoutConversationAndLimitsBindWithoutStartingServices() {
        var env = new MockEnvironment().withProperty("kb.conversation.topic.enabled", "true");
        assertThatThrownBy(() -> ConversationEnvironmentValidator.validate(env)).isInstanceOf(IllegalArgumentException.class);
        env.withProperty("kb.conversation.enabled", "true")
                .withProperty("kb.conversation.secret", "0123456789abcdef0123456789abcdef")
                .withProperty("kb.conversation.ai-base-url", "http://ai.invalid")
                .withProperty("kb.conversation.topic.max-spaces", "2")
                .withProperty("kb.conversation.topic.max-documents", "10");
        assertThatCode(() -> ConversationEnvironmentValidator.validate(env)).doesNotThrowAnyException();
        var value = Binder.get(env).bind("kb.conversation", Bindable.of(ConversationSettings.class)).get();
        assertThat(value.getTopic().getMaxSpaces()).isEqualTo(2);
        assertThat(value.getTopic().getMaxDocuments()).isEqualTo(10);
        env.setProperty("kb.conversation.topic.max-spaces", "6");
        assertThatThrownBy(() -> ConversationEnvironmentValidator.validate(env)).isInstanceOf(IllegalArgumentException.class);
    }
}
