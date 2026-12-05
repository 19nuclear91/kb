package com.zhishiku.kb.app.conversation.model;

import com.zhishiku.kb.common.enums.topic.ConversationKind;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * kb_conversation 表：本人私有会话与删除墓碑；禁止自动输出正文和执行资格。
 */
@Getter
@Setter
public class ConversationRow {
    /** 私有会话主键，也是专题ID。 */
    private Long id;
    /** 关联创建者用户ID，管理员无越权读取资格。 */
    private long ownerUserId;
    /** 不可变用途：CHAT普通问答，TOPIC私有专题。 */
    private ConversationKind kind = ConversationKind.CHAT;
    /** 本人自填标题；删除墓碑为空。 */
    private String title;
    /** 创建者作用域内的幂等请求标识。 */
    private String createRequestId;
    /** 原创建意图摘要，删除后保留以阻止同标识重建。 */
    private String creationDigest;
    /** 已分配的最后轮次序号，从0开始。 */
    private long lastTurnSeq;
    /** 关联唯一活动轮次UUID，无活动轮次为空。 */
    private UUID activeTurnId;
    /** 删除栅栏代次，初始0；删除时递增以拒绝迟到保存。 */
    private long executionEpoch;
    /** 创建时间，UTC时间戳。 */
    private Instant createdAt;
    /** 最近活动时间，UTC时间戳。 */
    private Instant updatedAt;
    /** 删除时间，UTC时间戳；空表示活动会话。 */
    private Instant deletedAt;
}

