package com.zhishiku.kb.app.domain.conflict;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.enums.conflict.ConflictResultReason;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * {@code kb_conflict_pair} 持久化实体，保存一份主文档与一份参考文档的执行事实。
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@TableName("kb_conflict_pair")
public class ConflictPairEntity {

    /** 数据库生成的比较对主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 所属个人检查 ID。 */
    private Long checkId;

    /** 本比较对固定参考来源绑定 ID。 */
    private Long referenceSourceId;

    /** app 与 AI 间唯一的单对执行 UUID。 */
    private UUID executionId;

    /** 与独立用量表一对一关联的随机身份；受限外键防孤儿，删除比较对不会删除额度事实。 */
    private UUID usageId;

    /** 执行代次，阻止旧代次迟到回调写入。 */
    private Long generation;

    /** 比较对执行状态：PENDING、RUNNING、COMPLETED、UNAVAILABLE、FAILED 或 CANCELLED，与结算状态分开。 */
    private ConflictPairState status;

    /** 可安全展示的固定原因：快照缺失、截断、空、无效、输入超限、预算或模型不可用、输出无效或截断、来源变化、超时、取消或依赖故障；正常完成时为空。 */
    private ConflictResultReason failureCode;

    /** 持久化唯一模型发送意图的时间。 */
    private OffsetDateTime sendIntentAt;

    /** 本比较对绝对截止时间。 */
    private OffsetDateTime deadlineAt;

    /** 本比较对开始执行时间。 */
    private OffsetDateTime startedAt;

    /** 本比较对生成终态时间。 */
    private OffsetDateTime finishedAt;

    /** 完整校验结果摘要，不替代疑点和证据字段。 */
    private String resultDigest;
}
