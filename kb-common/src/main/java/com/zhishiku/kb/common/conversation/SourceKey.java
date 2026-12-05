package com.zhishiku.kb.common.conversation;

import io.swagger.v3.oas.annotations.media.Schema;
/**
 * 固定文档版本身份，无当前版本回退。
 *
 * @param documentId 文档 ID
 * @param versionId  版本 ID
 */
@Schema(description = "固定来源版本身份，仍须按当前权限核验")
public record SourceKey(
        @Schema(description = "原来源文档正整数ID")
        long documentId,
        @Schema(description = "原来源版本正整数ID，不自动切换新版")
        long versionId
) implements Comparable<SourceKey> {
    public SourceKey {
        if (documentId <= 0 || versionId <= 0) {
            throw new IllegalArgumentException("来源身份无效");
        }
    }

    @Override
    public int compareTo(SourceKey other) {
        int documents = Long.compare(documentId, other.documentId);
        return documents != 0 ? documents : Long.compare(versionId, other.versionId);
    }
}

