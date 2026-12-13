package com.zhishiku.kb.app.knowledgegap.model;

import io.swagger.v3.oas.annotations.media.Schema;

/** 问题创建范围候选的最小只读投影；不包含授权列表或文档内容。 */
public final class KnowledgeGapScopeViews {
    private KnowledgeGapScopeViews() {
    }

    @Schema(name = "KnowledgeGapSpaceOption", description = "当前用户可读且未归档的空间选择项")
    public record SpaceOption(
            @Schema(description = "空间精确整数身份；创建问题后作为不可变空间归属", example = "9007199254740993")
            long spaceId,
            @Schema(description = "当前授权范围内可展示的空间名称")
            String name
    ) {
    }

    @Schema(name = "KnowledgeGapScopeDocumentOption", description = "所选空间内当前可读文档的最小选择项")
    public record DocumentOption(
            @Schema(description = "文档精确整数身份；不代表版本或正文快照", example = "9007199254740995")
            long documentId,
            @Schema(description = "当前可读文档标题")
            String title
    ) {
    }
}
