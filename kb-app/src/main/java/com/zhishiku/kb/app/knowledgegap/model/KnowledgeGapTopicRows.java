package com.zhishiku.kb.app.knowledgegap.model;

import java.time.Instant;

/** 知识问题主题目录的持久化行投影；不包含问题描述或分类历史正文。 */
public final class KnowledgeGapTopicRows {
    private KnowledgeGapTopicRows() {
    }

    /**
     * 全局主题目录事实。
     * @param id 稳定主题身份，改名或停用时保持不变
     * @param name NFC 规范化且全局唯一的主题名称
     * @param enabled 是否可供后续问题分类选择
     * @param version 非负目录版本，每次有效改名或启停递增
     * @param createdBy 首次创建该主题的操作者用户ID
     * @param createdAt 服务端创建时间
     * @param updatedAt 最近一次目录变更时间
     */
    public record Topic(
            long id,
            String name,
            boolean enabled,
            long version,
            long createdBy,
            Instant createdAt,
            Instant updatedAt
    ) {
        @Override
        public String toString() {
            return "KnowledgeGapTopic[redacted]";
        }
    }

    /**
     * 主题目录幂等命令回执行。
     * @param requestId 客户端请求标识
     * @param actorUserId 首次执行操作者用户ID
     * @param operation CREATE、RENAME、ENABLE 或 DISABLE
     * @param topicId 操作前目标主题ID；创建时为空
     * @param expectedVersion 操作前预期目录版本；创建时为空
     * @param inputDigest 规范化命令载荷摘要，不包含原始主题名称
     * @param resultTopicId 命令首次执行产生或更新的稳定主题ID
     * @param resultVersion 命令首次执行后的主题目录版本
     */
    public record Command(
            String requestId,
            long actorUserId,
            String operation,
            Long topicId,
            Long expectedVersion,
            String inputDigest,
            long resultTopicId,
            long resultVersion
    ) {
        @Override
        public String toString() {
            return "KnowledgeGapTopicCommand[redacted]";
        }
    }

    /**
     * 问题单当前主题分配的独立修订事实。
     * @param gapId 问题单稳定身份
     * @param currentTopicId 当前主主题身份；为空表示未分类
     * @param topicRevision 独立于工作流版本的分类修订号
     * @param currentTopicName 当前主题名称；未分类时为空
     * @param currentTopicEnabled 当前主题是否启用；未分类时为空
     */
    public record Assignment(
            long gapId,
            Long currentTopicId,
            long topicRevision,
            String currentTopicName,
            Boolean currentTopicEnabled
    ) {
    }

    /**
     * 一条追加式主题变更事实。
     * @param gapId 被分类的问题单ID
     * @param revision 本次分类后的独立修订号
     * @param fromTopicId 变更前主题ID；首次分类时为空
     * @param fromTopicName 变更前主题当前名称；主题不存在时不返回正文
     * @param fromTopicEnabled 变更前主题当前启用状态
     * @param toTopicId 变更后主题ID；清除分类时为空
     * @param toTopicName 变更后主题当前名称
     * @param toTopicEnabled 变更后主题当前启用状态
     * @param actorUserId 分类操作者ID
     * @param occurredAt 数据库记录的分类时间
     */
    public record History(
            long gapId,
            long revision,
            Long fromTopicId,
            String fromTopicName,
            Boolean fromTopicEnabled,
            Long toTopicId,
            String toTopicName,
            Boolean toTopicEnabled,
            long actorUserId,
            Instant occurredAt
    ) {
    }

    /**
     * 分类命令的不可变幂等回执行。
     * @param requestId 客户端请求标识
     * @param actorUserId 首次执行的合格操作者ID
     * @param gapId 问题单身份
     * @param expectedTopicRevision 首次命令的预期主题修订号
     * @param inputDigest 规范化分类载荷摘要
     * @param resultTopicId 命令执行后的主主题ID；未分类时为空
     * @param resultTopicRevision 命令执行后的主题修订号
     * @param changed 本次执行是否改变了主题
     */
    public record ClassificationCommand(
            String requestId,
            long actorUserId,
            long gapId,
            long expectedTopicRevision,
            String inputDigest,
            Long resultTopicId,
            long resultTopicRevision,
            boolean changed
    ) {
        @Override
        public String toString() {
            return "KnowledgeGapTopicClassificationCommand[redacted]";
        }
    }
}
