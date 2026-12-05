package com.zhishiku.kb.app.mapper.topic;

import com.zhishiku.kb.app.domain.topic.TopicMemberRow;
import com.zhishiku.kb.app.domain.topic.TopicRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 专题范围只允许首次写入及删除清理，没有更新入口。 */
@Mapper
public interface TopicMapper {
    TopicRow find(
            @Param("conversationId")
            long conversationId
    );

    List<TopicMemberRow> members(
            @Param("conversationId")
            long conversationId
    );

    int insert(TopicRow row);

    int insertMember(TopicMemberRow row);

    int delete(
            @Param("conversationId")
            long conversationId
    );
}
