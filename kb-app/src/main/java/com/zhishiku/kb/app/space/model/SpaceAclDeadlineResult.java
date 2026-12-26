package com.zhishiku.kb.app.space.model;

import com.zhishiku.kb.common.security.SpaceAclSummary;
import io.swagger.v3.oas.annotations.media.Schema;

/** 一条空间 ACL 明确期限变更后的稳定回执。 */
@Schema(description = "空间授权期限变更回执")
public record SpaceAclDeadlineResult(
        @Schema(description = "变更后的空间 ACL 与有效期/复核投影")
        SpaceAclSummary acl,
        @Schema(description = "本次是否已提交授权期限变更")
        boolean changed,
        @Schema(description = "是否从首次成功审计快照重放")
        boolean replayed
) {
}
