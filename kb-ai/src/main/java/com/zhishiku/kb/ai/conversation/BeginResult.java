package com.zhishiku.kb.ai.conversation;

import io.swagger.v3.oas.annotations.media.Schema;
import com.zhishiku.kb.common.enums.topic.ConversationKind;

import java.util.UUID;

/**
 * 内部首次或重放结果
 *
 * @param conversationId 会话 ID
 * @param turnId         轮次 ID
 * @param turnSeq        轮次序号
 * @param status         生成状态
 * @param replayed       是否重放
 * @param execution      首次执行资格
 */
@Schema(description = "内部首次或重放结果")
public record BeginResult(
        @Schema(description = "服务端确认的会话正整数ID")
        long conversationId,
        @Schema(description = "原轮次UUID；核对无轮次时为空", nullable = true)
        UUID turnId,
        @Schema(description = "轮次序号；核对无轮次时为0")
        long turnSeq,
        @Schema(description = "原轮次状态；核对无轮次时为空", nullable = true)
        String status,
        @Schema(description = "是否仅返回原轮次，不得再次生成")
        boolean replayed,
        @Schema(description = "首次受理时内部执行资格；不得返回浏览器", nullable = true)
        ExecutionKey execution,
        @Schema(description = "CHAT普通会话，TOPIC私有专题")
        ConversationKind kind,
        @Schema(description = "专题不可变范围SHA-256摘要，CHAT为空", nullable = true)
        String scopeDigest
) {
    /** 仅兼容进程内普通会话调用；HTTP响应始终先通过严格共享协议解析。 */
    public BeginResult(long conversationId, UUID turnId, long turnSeq, String status, boolean replayed, ExecutionKey execution) {
        this(conversationId, turnId, turnSeq, status, replayed, execution, ConversationKind.CHAT, null);
    }
}

