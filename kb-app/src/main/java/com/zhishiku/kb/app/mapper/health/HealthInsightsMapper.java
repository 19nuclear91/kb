package com.zhishiku.kb.app.mapper.health;

import com.zhishiku.kb.app.domain.dto.health.HealthInsightsRows;
import com.zhishiku.kb.app.domain.dto.health.HealthInsightsSelection;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 洞察只读取活动文档计数和隐私门槛以上主题聚合，不查询问题或文档正文。 */
@Mapper
public interface HealthInsightsMapper {
    HealthInsightsRows.ScoreFacts scoreFacts(
            @Param("selection")
            HealthInsightsSelection selection
    );

    List<HealthInsightsRows.TopicAggregate> topicAggregates(
            @Param("selection")
            HealthInsightsSelection selection
    );
}
