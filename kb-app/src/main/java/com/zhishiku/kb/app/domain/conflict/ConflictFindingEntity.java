package com.zhishiku.kb.app.domain.conflict;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhishiku.kb.common.enums.conflict.ConflictFindingType;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * {@code kb_conflict_finding} 持久化实体，保存经校验的单条数值或期限疑点。
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@TableName("kb_conflict_finding")
public class ConflictFindingEntity {

    /** 数据库生成的疑点主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 所属比较对 ID。 */
    private Long pairId;

    /** 比较对内固定序号，从零开始。 */
    private Integer ordinal;

    /** 疑点类型：AMOUNT金额、RATIO比例、QUANTITY数量、DATE日期或DEADLINE办理期限。 */
    private ConflictFindingType type;

    /** 双方规定共同涉及的事项。 */
    private String subject;

    /** 主文档中与事项相关的原始表述。 */
    private String mainStatement;

    /** 参考文档中与事项相关的原始表述。 */
    private String referenceStatement;

    /** 主文档的数值原文，可空表示非数值或未可靠提取。 */
    private String mainRawValue;

    /** 参考文档的数值原文，可空表示非数值或未可靠提取。 */
    private String referenceRawValue;

    /** 主文档数值单位原文。 */
    private String mainUnit;

    /** 参考文档数值单位原文。 */
    private String referenceUnit;

    /** 主文档数值约束方向原文，如不超过或至少。 */
    private String mainComparator;

    /** 参考文档数值约束方向原文。 */
    private String referenceComparator;

    /** 双方适用条件的结构化 JSON 文本。 */
    private String conditionsJson;

    /** 模型提出的疑点说明，属于个人检查内容。 */
    private String reason;

    /** 尚待核实信息的结构化 JSON 文本。 */
    private String needsReviewJson;

    /** 疑点保存时间。 */
    private OffsetDateTime createdAt;
}
