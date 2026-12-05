package com.zhishiku.kb.app.domain.vo.topic;

import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/** 专题公开投影，不包含内部执行资格或范围摘要。 */
public final class TopicViews {
    private TopicViews() {
    }

    @Schema(description = "专题创建配置；关闭不代表本人已有内容被删除")
    public record Options(
            @Schema(description = "固定协议TOPIC_RESEARCH_V1")
            String protocolVersion,
            @Schema(description = "app当前是否接受新专题及候选查询")
            boolean enabled,
            @Schema(description = "当前最多选择空间个数，1至5")
            int maxSpaces,
            @Schema(description = "当前最多选择文档个数，1至50")
            int maxDocuments
    ) {
    }

    @Schema(description = "当前有资格选择的空间或文档，选择不授予额外权限")
    public record Candidate(
            @Schema(description = "所选资源正整数ID字符串")
            String id,
            @Schema(description = "当前获准的资源名称")
            String label,
            @Schema(description = "文档所属空间获准名称；空间候选为空", nullable = true)
            String spaceName
    ) {
    }

    @Schema(description = "在当前资格集合中分页的候选结果")
    public record Candidates(
            @Schema(description = "固定协议TOPIC_RESEARCH_V1")
            String protocolVersion,
            @Schema(description = "当前页获准候选，不含正文")
            List<Candidate> items,
            @Schema(description = "当前资格集合是否还有下一页")
            boolean hasMore,
            @Schema(description = "仅hasMore为true时返回非空游标", nullable = true)
            String nextCursor
    ) {
    }

    @Schema(description = "本人专题创建结果的最小身份回执")
    public record Created(
            @Schema(description = "固定协议TOPIC_RESEARCH_V1")
            String protocolVersion,
            @Schema(description = "新专题与其唯一会话的正整数ID字符串")
            String conversationId,
            @Schema(description = "是否返回匹配的原创建结果，不会重新创建")
            boolean replayed
    ) {
    }

    @Schema(description = "原选择位置及当前获准资源信息，不可用时不返回旧名称或身份")
    public record Member(
            @Schema(description = "原选择顺序，从0开始，始终保留")
            int ordinal,
            @Schema(description = "AVAILABLE可显示，UNAVAILABLE当前不可显示，不披露具体原因")
            String status,
            @Schema(description = "当前获准的资源正整数ID字符串；不可用为空", nullable = true)
            String id,
            @Schema(description = "当前获准名称；不可用为空", nullable = true)
            String label
    ) {
    }

    @Schema(description = "本人专题不可编辑的范围及当前可见投影")
    public record Scope(
            @Schema(description = "固定协议TOPIC_RESEARCH_V1")
            String protocolVersion,
            @Schema(description = "本人专题的会话ID字符串")
            String conversationId,
            @Schema(description = "SPACES空间动态成员，DOCUMENTS固定文档身份")
            TopicScopeType scopeType,
            @Schema(description = "按原选择顺序返回获准项或通用占位")
            List<Member> members,
            @Schema(description = "本次读取时间，UTC ISO-8601")
            Instant asOf
    ) {
    }
}
