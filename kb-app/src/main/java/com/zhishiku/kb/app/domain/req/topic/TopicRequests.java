package com.zhishiku.kb.app.domain.req.topic;

import com.zhishiku.kb.common.domain.dto.topic.TopicScope;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** 公开专题请求；由严格解码器检查 JSON 类型与字段。 */
public final class TopicRequests {
    private TopicRequests() {
    }

    @Schema(description = "创建本人专题；空间与文档两种范围只能选择一种")
    public record Create(
            @Schema(description = "自填标题，去首尾空白后1至200个Unicode码点；省略为专题研究")
            String title,
            @Schema(description = "本人幂等请求标识，1至128个Unicode码点；与X-Request-Id同时出现须一致")
            String requestId,
            @Schema(description = "SPACES选空间动态成员；DOCUMENTS选固定文档集合")
            TopicScopeType scopeType,
            @Schema(description = "SPACES必传1至5个不同空间正整数ID字符串；DOCUMENTS必须省略", nullable = true)
            List<String> spaceIds,
            @Schema(description = "DOCUMENTS必传1至50个不同文档正整数ID字符串；SPACES必须省略", nullable = true)
            List<String> documentIds
    ) {
        public Create {
            spaceIds = spaceIds == null ? null : List.copyOf(spaceIds);
            documentIds = documentIds == null ? null : List.copyOf(documentIds);
        }

        public TopicScope scope() {
            if (scopeType == null || (scopeType == TopicScopeType.SPACES ? documentIds != null || spaceIds == null
                    : spaceIds != null || documentIds == null)) {
                throw new IllegalArgumentException("专题范围类型无效");
            }
            return new TopicScope(scopeType, (scopeType == TopicScopeType.SPACES ? spaceIds : documentIds)
                    .stream().map(Long::parseLong).toList());
        }

        @Override
        public String toString() {
            return "TopicCreate[redacted]";
        }
    }

    @Schema(description = "本人当前可检索资源的有界候选查询")
    public record Candidates(
            @Schema(description = "名称字面包含关键词，去空白后最多100个Unicode码点；省略不限")
            String keyword,
            @Schema(description = "每页条数，默认20，范围1至100")
            int limit,
            @Schema(description = "同一用户/用途/条件的下一页游标，最多4096字符；首页省略", nullable = true)
            String cursor
    ) {
        @Override
        public String toString() {
            return "TopicCandidates[redacted]";
        }
    }
}
