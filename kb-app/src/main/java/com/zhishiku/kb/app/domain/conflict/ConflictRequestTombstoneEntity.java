package com.zhishiku.kb.app.domain.conflict;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhishiku.kb.app.enums.conflict.ConflictTombstoneState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandType;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * {@code kb_conflict_request_tombstone} 持久化实体，永久阻断已清理请求标识重放。
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@TableName("kb_conflict_request_tombstone")
public class ConflictRequestTombstoneEntity {

    /** 原请求 UUID 的单向摘要，作为墓碑唯一身份。 */
    @TableId(value = "request_hash", type = IdType.INPUT)
    private String requestHash;

    /** 被清理请求类型：CREATE创建或DELETE_CONTENT本人删除；不保存其用户或资料归属。 */
    private ConflictCommandType requestType;

    /** 固定墓碑状态 CONTENT_ERASED，表明原请求对应的个人内容已经清理。 */
    private ConflictTombstoneState state;

    /** 个人内容清理完成时间。 */
    private OffsetDateTime clearedAt;
}
