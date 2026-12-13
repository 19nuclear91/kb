package com.zhishiku.kb.app.service.health;

import com.zhishiku.kb.app.domain.vo.health.HealthScanCandidatesVo;
import com.zhishiku.kb.app.domain.vo.health.HealthScanOverviewVo;

/** 单空间扫描状态及经当前文档资格过滤的固定版本候选读取。 */
public interface HealthScanReadService {
    HealthScanOverviewVo overview(long spaceId);

    HealthScanCandidatesVo currentCandidates(long spaceId);
}
