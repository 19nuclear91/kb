package com.zhishiku.kb.app.domain.conflict;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhishiku.kb.common.enums.conflict.ConflictSettlementStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * {@code kb_conflict_usage} 持久化实体，独立保存冲突分析用量和额度结算事实。
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@TableName("kb_conflict_usage")
public class ConflictUsageEntity {

    /** 本次单对额度用量的随机固定身份，不关联个人内容主键。 */
    @TableId(value = "usage_id", type = IdType.INPUT)
    private UUID usageId;

    /** 执行身份的单向摘要，用于用量核对且不含文档标识。 */
    private String executionDigest;

    /** 本次额度结算所属部门 ID。 */
    private Long departmentId;

    /** 实际使用的独立模型消息格式身份。 */
    private String formatIdentity;

    /** 调用前按现有部门额度策略取得的 token 预留量。 */
    private Long reservationTokens;

    /** 调用状态：NOT_INVOKED未调用、KNOWN真实用量已知、UNKNOWN实际用量未知。 */
    private ConflictUsageStatus usageStatus;

    /** 可靠统计的输入 token 数；未知时为空。 */
    private Long promptTokens;

    /** 可靠统计的输出 token 数；未知时为空。 */
    private Long completionTokens;

    /** 可靠统计的总 token 数；未知时为空。 */
    private Long totalTokens;

    /** 额度结算状态：NOT_REQUIRED、RESERVED、PENDING、SETTLED 或 REVIEW。 */
    private ConflictSettlementStatus settlementStatus;

    /** 原结算命令 UUID，重复收尾沿用同一身份。 */
    private UUID settlementId;

    /** 额度服务返回的无正文结算回执。 */
    private String settlementReceipt;

    /** 用量事实创建时间。 */
    private OffsetDateTime createdAt;

    /** 原分析执行终结时间。 */
    private OffsetDateTime executionFinalizedAt;

    /** 额度结算确认时间，未确认时为空。 */
    private OffsetDateTime settledAt;

    /** 按既有 AI usage 保留策略计算的用量事实清理时间。 */
    private OffsetDateTime retentionUntil;
}
