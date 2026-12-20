package com.zhishiku.kb.app.mapper.answercard;

import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactRows;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;

/** 影响待办的有界查询；SQL 在截取前执行当前主体、卡片空间和全部原依据授权。 */
@Mapper
public interface AnswerCardImpactQueryMapper {
    List<AnswerCardImpactRows.Task> mine(
            @Param("actor")
            long actor,
            @Param("spaceId")
            Long spaceId,
            @Param("status")
            String status,
            @Param("afterId")
            Long afterId,
            @Param("limit")
            int limit
    );

    List<AnswerCardImpactRows.Task> documents(
            @Param("actor")
            long actor,
            @Param("documentId")
            long documentId,
            @Param("versionId")
            long versionId,
            @Param("status")
            String status,
            @Param("afterId")
            Long afterId,
            @Param("limit")
            int limit
    );

    AnswerCardImpactRows.Task task(
            @Param("actor")
            long actor,
            @Param("taskId")
            long taskId
    );

    List<AnswerCardImpactRows.Source> sources(
            @Param("actor")
            long actor,
            @Param("taskId")
            long taskId
    );

    List<AnswerCardImpactRows.Change> changes(
            @Param("actor")
            long actor,
            @Param("taskId")
            long taskId,
            @Param("afterPosition")
            Long afterPosition,
            @Param("afterId")
            Long afterId,
            @Param("limit")
            int limit
    );

    List<AnswerCardImpactRows.History> history(
            @Param("actor")
            long actor,
            @Param("taskId")
            long taskId,
            @Param("afterId")
            Long afterId,
            @Param("limit")
            int limit
    );

    List<AnswerCardImpactRows.Count> documentCounts(
            @Param("actor")
            long actor,
            @Param("documentId")
            long documentId,
            @Param("versionId")
            long versionId
    );

    String documentCoverage(
            @Param("documentId")
            long documentId,
            @Param("versionId")
            long versionId
    );

    AnswerCardImpactRows.Initialization initialization();
}
