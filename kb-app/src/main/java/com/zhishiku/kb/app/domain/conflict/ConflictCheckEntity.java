package com.zhishiku.kb.app.domain.conflict;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * {@code kb_conflict_check} 持久化实体，保存本人检查的受理和生命周期信息。
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@TableName("kb_conflict_check")
public class ConflictCheckEntity {

    /** 数据库生成的检查主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 发起检查的用户 ID，仅用于本人归属核验。 */
    private Long ownerUserId;

    /** 创建时认证代次；内部执行许可比较当前代次，不保存或传递原始会话令牌。 */
    private Long ownerAuthEpoch;

    /** 原创建请求 UUID 的 SHA-256 摘要，用于永久防重放。 */
    private String createRequestHash;

    /** 创建请求规范化载荷摘要，用于幂等冲突核验。 */
    private String payloadHash;

    /** 检查整体状态：PENDING、RUNNING、COMPLETED、INCOMPLETE 或 CANCELLED，不代表额度结算状态。 */
    private ConflictCheckState status;

    /** 服务端受理时间。 */
    private OffsetDateTime createdAt;

    /** 首个比较对开始执行的时间，未启动时为空。 */
    private OffsetDateTime startedAt;

    /** 所有比较对终结或取消胜出的时间，未终结时为空。 */
    private OffsetDateTime finishedAt;

    /** 个人内容自动清理时间，为整体执行终结时间后 180 天。 */
    private OffsetDateTime contentExpiresAt;

    /** 创建时冻结的有效分析配置指纹。 */
    private String configFingerprint;
}
