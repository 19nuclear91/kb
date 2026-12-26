package com.zhishiku.kb.app.space.model;

import com.zhishiku.kb.common.security.SpaceAclSummary;
import io.swagger.v3.oas.annotations.media.Schema;

/** 文档例外期限修改后的最小授权投影和幂等状态。 */
@Schema(description = "文档例外授权期限变更回执")
public record DocumentAclDeadlineResult(
        @Schema(description = "期限变更后的授权条目及其当前所属空间、复核状态")
        SpaceAclSummary acl,
        @Schema(description = "本次是否提交了期限变更")
        boolean changed,
        @Schema(description = "是否从首次成功审计快照重放")
        boolean replayed
) {
}
