package com.zhishiku.kb.app.mapper.topic;

import com.zhishiku.kb.app.domain.dto.topic.TopicCandidateRow;
import com.zhishiku.kb.app.conversation.model.CitationView;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.domain.dto.topic.TopicScope;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 专题选择与当前资源事实相交；所选ID与授权空间始终独立传入。 */
@Mapper
public interface TopicResourceMapper {
    List<TopicCandidateRow> candidates(
            @Param("type")
            TopicScopeType type,
            @Param("selectedIds")
            List<Long> selectedIds,
            @Param("pattern")
            String pattern,
            @Param("afterId")
            Long afterId,
            @Param("limit")
            int limit,
            @Param("spaceIds")
            List<Long> spaceIds,
            @Param("principalKeys")
            List<String> principalKeys,
            @Param("clearance")
            short clearance
    );

    List<TopicCandidateRow> documentNames(
            @Param("selectedIds")
            List<Long> selectedIds,
            @Param("spaceIds")
            List<Long> spaceIds,
            @Param("principalKeys")
            List<String> principalKeys,
            @Param("clearance")
            short clearance
    );

    List<SourceKey> inScope(
            @Param("topic")
            TopicScope topic,
            @Param("sources")
            List<SourceKey> sources
    );

    int matchingChunks(
            @Param("citations")
            List<CitationView> citations
    );
}
