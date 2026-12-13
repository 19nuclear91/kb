package com.zhishiku.kb.app.service.health;

import com.zhishiku.kb.app.domain.vo.health.KnowledgeHealthInsightsVo;

/** 当前雷达获权人员可读的单空间健康评分与主题聚合。 */
public interface HealthInsightsReadService {
    KnowledgeHealthInsightsVo read(long spaceId);
}
