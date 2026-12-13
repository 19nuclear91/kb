package com.zhishiku.kb.app.knowledgegap.model;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/** 知识问题主题目录的最小管理 API 响应。 */
public final class KnowledgeGapTopicViews {
    private KnowledgeGapTopicViews() {
    }

    @Schema(name = "KnowledgeGapTopic", description = "跨空间统一的知识问题主题目录项")
    public record Topic(
            @Schema(description = "稳定主题ID；改名或停用后仍保持原值", example = "9007199254740993")
            long topicId,
            @Schema(description = "当前 NFC 规范化主题名称；启用和停用主题均占用全局名称")
            String name,
            @Schema(description = "是否可供后续问题分类选择；FALSE时既有问题绑定和历史仍保留")
            boolean enabled,
            @Schema(description = "主题目录当前版本；改名或启停后递增", example = "2")
            long version,
            @Schema(description = "主题首次创建时间，UTC ISO-8601 格式")
            Instant createdAt,
            @Schema(description = "主题最近一次目录修改时间，UTC ISO-8601 格式")
            Instant updatedAt
    ) {
    }

    @Schema(name = "KnowledgeGapTopicReceipt", description = "主题目录写入的最小幂等回执")
    public record Receipt(
            @Schema(description = "稳定主题ID；后续改名或停用不改变该身份", example = "9007199254740993")
            long topicId,
            @Schema(description = "本次命令首次成功后的主题目录版本", example = "2")
            long resultVersion,
            @Schema(description = "是否返回与原请求标识、规范化载荷匹配的既有回执")
            boolean replayed
        ) {
    }

    @Schema(name = "KnowledgeGapTopicReference", description = "问题分类读取时当前可见的主题名称和启用事实")
    public record TopicReference(
            @Schema(description = "稳定主题ID", example = "9007199254740993")
            long topicId,
            @Schema(description = "主题当前名称；分类历史不保存名称快照")
            String name,
            @Schema(description = "主题当前是否启用；停用主题仍可出现在历史中")
            boolean enabled
    ) {
    }

    @Schema(name = "KnowledgeGapTopicActor", description = "分类历史操作者的当前最小显示身份")
    public record Actor(
            @Schema(description = "操作者稳定用户ID", example = "9007199254740995")
            long userId,
            @Schema(description = "当前可展示标签；不可用时为空", nullable = true)
            String label
    ) {
    }

    @Schema(name = "KnowledgeGapTopicHistoryItem", description = "单次主主题分类变化；不含问题正文或工作流状态")
    public record HistoryItem(
            @Schema(description = "分类变化后的独立主题修订号", example = "3")
            long revision,
            @Schema(description = "变化前主题；首次分类时为空", nullable = true)
            TopicReference fromTopic,
            @Schema(description = "变化后主题；清除分类时为空", nullable = true)
            TopicReference toTopic,
            @Schema(description = "执行本次分类变化的合格人员")
            Actor actor,
            @Schema(description = "服务端记录的分类时间，UTC ISO-8601 格式")
            Instant occurredAt
    ) {
    }

    @Schema(name = "KnowledgeGapTopicHistoryPage", description = "当前主主题事实及当前获准读取的有界分类历史页")
    public record HistoryPage(
            @Schema(description = "当前可选主主题；未分类时为空", nullable = true)
            TopicReference currentTopic,
            @Schema(description = "当前独立主题修订号，不等同于问题工作流版本", example = "3")
            long topicRevision,
            @ArraySchema(schema = @Schema(implementation = HistoryItem.class),
                    arraySchema = @Schema(description = "按主题修订号正序排列的分类变化事实"))
            List<HistoryItem> items,
            @Schema(description = "服务端是否存在下一页")
            boolean hasMore,
            @Schema(description = "绑定当前操作者和问题目标的下一页游标；无下一页时为空", nullable = true)
            String nextCursor
    ) {
        public HistoryPage {
            items = List.copyOf(items);
        }
    }

    @Schema(name = "KnowledgeGapTopicClassificationReceipt", description = "主主题分类命令的幂等回执")
    public record ClassificationReceipt(
            @Schema(description = "被分类问题单的稳定ID", example = "9007199254740993")
            long gapId,
            @Schema(description = "分类后的主主题ID；为空表示未分类", nullable = true, example = "9007199254740995")
            Long topicId,
            @Schema(description = "分类后的独立主题修订号", example = "3")
            long topicRevision,
            @Schema(description = "本次命令是否实际改变了当前分类")
            boolean changed,
            @Schema(description = "是否返回同一请求标识和载荷的原回执")
            boolean replayed
    ) {
    }
}
