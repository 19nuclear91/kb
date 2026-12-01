package com.zhishiku.kb.app.domain.conflict;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandType;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * {@code kb_conflict_command_receipt} 持久化实体，保存个人写入命令的无正文幂等回执。
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@TableName("kb_conflict_command_receipt")
public class ConflictCommandReceiptEntity {

    /** 数据库生成的命令回执主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 原命令请求 UUID 的 SHA-256 摘要。 */
    private String requestHash;

    /** 命令类型：CREATE创建、CANCEL取消、DELETE_CONTENT删除个人内容、SAVE_REVIEW保存复核。 */
    private ConflictCommandType commandType;

    /** 规范化命令载荷摘要，用于重试绑定核验。 */
    private String payloadHash;

    /** 命令状态：ACCEPTED、COMPLETED 或 REJECTED。 */
    private ConflictCommandState state;

    /** 原操作固定结果码；成功时为空。 */
    private ConflictErrorCode resultCode;

    /** 原操作目标的不透明内部 ID，不能单独授权读取。 */
    private String targetOpaqueId;

    /** 原操作所属检查 ID，清除检查内容时一并清理回执。 */
    private Long checkId;

    /** 提交命令的用户 ID。 */
    private Long ownerUserId;

    /** 回执创建时间。 */
    private OffsetDateTime createdAt;
}
