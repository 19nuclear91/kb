package com.zhishiku.kb.app.service.health;

import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;

import java.util.List;

/** 执行一次已领取扫描，并在每个有界批次间续租。 */
public interface HealthScanTaskProcessor {
    List<HealthScanRows.Candidate> process(HealthScanRows.Task task, Runnable renewLease);
}
