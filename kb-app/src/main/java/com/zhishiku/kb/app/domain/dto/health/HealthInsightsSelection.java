package com.zhishiku.kb.app.domain.dto.health;

import java.time.LocalDate;
import java.util.List;

/** 同一数据库时间锚点下健康洞察使用的单空间、固定业务日期和当前授权范围。 */
public record HealthInsightsSelection(
        long spaceId,
        LocalDate asOfDate,
        LocalDate fromDate,
        LocalDate throughDate,
        String businessTimeZone,
        List<Long> visibleSpaceIds,
        List<String> principalKeys,
        short clearanceLevel
) {
    public HealthInsightsSelection {
        visibleSpaceIds = List.copyOf(visibleSpaceIds);
        principalKeys = List.copyOf(principalKeys);
    }
}
