package com.zhishiku.kb.app.domain.conflict;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhishiku.kb.common.enums.conflict.ConflictEvidenceField;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * {@code kb_conflict_evidence} 持久化实体，保存疑点双方可精确核对的原文位置。
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@TableName("kb_conflict_evidence")
public class ConflictEvidenceEntity {

    /** 数据库生成的证据主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 所属疑点 ID。 */
    private Long findingId;

    /** 固定主文档或参考文档来源绑定 ID。 */
    private Long sourceId;

    /** 证据所属一侧：MAIN主文档或REFERENCE参考文档。 */
    private ConflictSourceRole side;

    /** 来源中的结构块序号。 */
    private Integer blockIndex;

    /** 证据字段类型：BODY正文或TABLE_CELL表格单元格。 */
    private ConflictEvidenceField field;

    /** 表格单元格行号；正文证据时为空。 */
    private Integer rowIndex;

    /** 表格单元格列号；正文证据时为空。 */
    private Integer columnIndex;

    /** 原文起始 Unicode code point 索引，包含该位置。 */
    private Integer startCodePoint;

    /** 原文结束 Unicode code point 索引，不包含该位置。 */
    private Integer endCodePoint;

    /** 与固定来源区间逐字匹配的引文。 */
    private String quote;
}
