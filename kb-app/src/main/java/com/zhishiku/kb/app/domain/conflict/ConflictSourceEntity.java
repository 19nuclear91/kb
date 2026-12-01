package com.zhishiku.kb.app.domain.conflict;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhishiku.kb.app.enums.conflict.ConflictSnapshotState;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * {@code kb_conflict_source} 持久化实体，绑定检查实际使用的固定文档与快照。
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@TableName("kb_conflict_source")
public class ConflictSourceEntity {

    /** 数据库生成的来源绑定主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 所属个人检查 ID。 */
    private Long checkId;

    /** 固定来源角色：MAIN 主文档，REFERENCE 参考文档。 */
    private ConflictSourceRole role;

    /** 在本角色内的固定顺序，从零开始。 */
    private Integer ordinal;

    /** 来源文档 ID。 */
    private Long documentId;

    /** 固定发布版本 ID。 */
    private Long versionId;

    /** 产生完整可用解析快照的任务 ID；快照不可用时为空。 */
    private Long parseTaskId;

    /** 解析任务执行代次，区分同任务重试产生的快照；快照不可用时为空。 */
    private Long parseGeneration;

    /** 解析器名称及版本长度前缀编码后的SHA-256身份摘要；快照不可用时为空。 */
    private String parserIdentity;

    /** 快照准入状态；只有AVAILABLE时才有结构摘要和实际输入摘要。 */
    private ConflictSnapshotState snapshotState;

    /** 完整有序正文和表格结构的 SHA-256 摘要；仅快照可用时存在。 */
    private String structureDigest;

    /** 适用期声明修订号；0表示该版本没有适用期声明行。 */
    private long applicabilityRevision;

    /** 截止日期类型：UNDECLARED未声明、OPEN_ENDED明确长期有效、DATE明确截止日期；生效日单独保存。 */
    private ConflictApplicabilityKind applicabilityKind;

    /** 适用期生效日期，未声明时为空。 */
    private LocalDate effectiveFrom;

    /** 适用期截止日期，按业务声明是否含当日解释。 */
    private LocalDate effectiveUntil;

    /** 规范化实际输入来源身份的摘要；仅快照可用时存在。 */
    private String inputDigest;

    /** 来源绑定创建时间。 */
    private OffsetDateTime createdAt;
}
