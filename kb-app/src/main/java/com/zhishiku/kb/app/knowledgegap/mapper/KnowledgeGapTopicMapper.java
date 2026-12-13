package com.zhishiku.kb.app.knowledgegap.mapper;

import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicRows;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 全局知识问题主题目录及不可变幂等回执的数据库边界。 */
@Mapper
public interface KnowledgeGapTopicMapper {
    List<KnowledgeGapTopicRows.Topic> list();

    List<KnowledgeGapTopicRows.Topic> enabledTopics();

    KnowledgeGapTopicRows.Topic find(
            @Param("topicId")
            long topicId
    );

    KnowledgeGapTopicRows.Topic lock(
            @Param("topicId")
            long topicId
    );

    KnowledgeGapTopicRows.Topic findByName(
            @Param("name")
            String name
    );

    /** 在同一事务中串行化全局目录变更，保证跨启用/停用状态的名称唯一及请求重放。 */
    int lockCatalog();

    Long catalogRevision();

    int advanceCatalogRevision(
            @Param("expectedRevision")
            long expectedRevision
    );

    KnowledgeGapTopicRows.Topic insertTopic(
            @Param("name")
            String name,
            @Param("actorUserId")
            long actorUserId
    );

    KnowledgeGapTopicRows.Topic rename(
            @Param("topicId")
            long topicId,
            @Param("expectedVersion")
            long expectedVersion,
            @Param("name")
            String name
    );

    KnowledgeGapTopicRows.Topic setEnabled(
            @Param("topicId")
            long topicId,
            @Param("expectedVersion")
            long expectedVersion,
            @Param("enabled")
            boolean enabled
    );

    KnowledgeGapTopicRows.Command command(
            @Param("requestId")
            String requestId
    );

    int insertCommand(
            @Param("command")
            KnowledgeGapTopicRows.Command command
    );

    KnowledgeGapTopicRows.Assignment assignment(
            @Param("gapId")
            long gapId
    );

    int lockClassificationRequest(
            @Param("requestId")
            String requestId
    );

    KnowledgeGapTopicRows.ClassificationCommand classificationCommand(
            @Param("requestId")
            String requestId
    );

    List<KnowledgeGapTopicRows.History> history(
            @Param("gapId")
            long gapId,
            @Param("afterRevision")
            Long afterRevision,
            @Param("limit")
            int limit
    );

    int insertHistory(
            @Param("history")
            KnowledgeGapTopicRows.History history
    );

    int insertClassificationCommand(
            @Param("command")
            KnowledgeGapTopicRows.ClassificationCommand command
    );
}
