package com.zhishiku.kb.app.domain.conflict;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhishiku.kb.common.enums.conflict.ConflictReviewDecision;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * {@code kb_conflict_review} 持久化实体，追加保存本人对疑点的复核意见。
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@TableName("kb_conflict_review")
public class ConflictReviewEntity {

    /** 数据库生成的复核修订主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 所属疑点 ID。 */
    private Long findingId;

    /** 同一疑点的单调递增修订号，从一开始。 */
    private Long revision;

    /** 本人复核结论：CONFLICT确认冲突、REASONABLE_DIFFERENCE合理差异、NEEDS_REVIEW待核实，不代表资料已修正。 */
    private ConflictReviewDecision decision;

    /** 本人填写的复核原因，属于个人检查内容。 */
    private String reason;

    /** 原复核命令 UUID 的摘要，用于幂等核验。 */
    private String commandHash;

    /** 复核修订提交时间。 */
    private OffsetDateTime createdAt;
}
