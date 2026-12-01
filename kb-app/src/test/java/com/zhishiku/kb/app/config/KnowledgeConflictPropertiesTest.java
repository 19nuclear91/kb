package com.zhishiku.kb.app.config;

import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KnowledgeConflictPropertiesTest {
    @Test
    void defaultsFeatureOffWithTheSharedProtocolVersion() {
        var properties = new KnowledgeConflictProperties();

        properties.validate();

        assertThat(properties.isEnabled()).isFalse();
        assertThat(properties.getProtocolVersion()).isEqualTo(ConflictProtocol.PROTOCOL_VERSION);
    }

    @Test
    void rejectsEnabledFeatureWithWeakKeyOrMismatchedProtocol() {
        var weakKey = new KnowledgeConflictProperties();
        weakKey.setEnabled(true);
        weakKey.setSecret("short");
        assertThatThrownBy(weakKey::validate).hasMessage("kb.document-conflict 配置无效或超出允许范围");

        var mismatched = new KnowledgeConflictProperties();
        mismatched.setProtocolVersion("kb-document-conflict-v2");
        assertThatThrownBy(mismatched::validate).hasMessage("kb.document-conflict 配置无效或超出允许范围");
    }
}
