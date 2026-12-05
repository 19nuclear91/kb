package com.zhishiku.kb.app.conversation.model;

import com.zhishiku.kb.common.enums.topic.ConversationKind;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

/**
 * 本人会话元数据
 *
 * @param id           会话 ID
 * @param title        标题
 * @param createdAt    创建时间
 * @param updatedAt    最近活动时间
 * @param lastTurnSeq  最后轮次序号
 * @param activeTurnId 活动轮次 ID
 */
@Schema(description = "本人会话元数据")
public record ConversationView(
        @Schema(description = "本人私有会话ID，也是专题ID")
        long id,
        @Schema(description = "本人会话标题")
        String title,
        @Schema(description = "创建时间，UTC ISO-8601")
        Instant createdAt,
        @Schema(description = "最近活动时间，UTC ISO-8601")
        Instant updatedAt,
        @Schema(description = "最后轮次序号，从0开始")
        long lastTurnSeq,
        @Schema(description = "唯一活动轮次UUID；无活动轮次为空", nullable = true)
        UUID activeTurnId,
        @Schema(description = "CHAT普通会话，TOPIC绑定不可变范围的私有专题")
        ConversationKind kind
) {
}

