package com.zhishiku.kb.common.domain.dto.topic;

import com.zhishiku.kb.common.config.TopicSettings;
import com.zhishiku.kb.common.conversation.RequestSignature;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;

/** 不可变的有序选择；不包含授权、名称、文档版本或正文快照。 */
public record TopicScope(
        TopicScopeType type,
        List<Long> ids
) {
    public TopicScope {
        if (type == null || ids == null || ids.isEmpty()
                || ids.size() > (type == TopicScopeType.SPACES ? TopicSettings.MAX_SPACES : TopicSettings.MAX_DOCUMENTS)) {
            throw new IllegalArgumentException("专题范围无效");
        }
        var unique = new HashSet<Long>();
        for (Long id : ids) {
            if (id == null || id <= 0 || !unique.add(id)) {
                throw new IllegalArgumentException("专题成员无效或重复");
            }
        }
        ids = List.copyOf(ids);
    }

    public String digest() {
        return digest("TOPIC_SCOPE_V1", null);
    }

    public String creationDigest(String normalizedTitle) {
        if (normalizedTitle == null || normalizedTitle.isBlank()) {
            throw new IllegalArgumentException("专题标题无效");
        }
        return digest("TOPIC_CREATE_V1", normalizedTitle);
    }

    private String digest(String version, String title) {
        try {
            var bytes = new ByteArrayOutputStream();
            try (var out = new DataOutputStream(bytes)) {
                out.writeUTF(version);
                out.writeUTF("TOPIC");
                out.writeUTF(type.name());
                if (title != null) {
                    byte[] text = title.getBytes(StandardCharsets.UTF_8);
                    out.writeInt(text.length);
                    out.write(text);
                }
                out.writeInt(ids.size());
                for (long id : ids) {
                    out.writeLong(id);
                }
            }
            return RequestSignature.sha256(bytes.toByteArray());
        } catch (IOException impossible) {
            throw new IllegalStateException("专题摘要编码失败");
        }
    }

    @Override
    public String toString() {
        return "TopicScope[redacted]";
    }
}
