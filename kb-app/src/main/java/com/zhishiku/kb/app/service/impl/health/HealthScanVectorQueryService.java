package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.mapper.health.HealthScanMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 每批向量近邻查询独立短事务，不将任务期限扩展为长连接事务。 */
@Service
@RequiredArgsConstructor
public class HealthScanVectorQueryService {
    private final HealthScanMapper mapper;
    private final HealthScanExecutionAccess access;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 8)
    public List<HealthScanRows.Neighbor> nearestNeighbors(HealthScanRows.Task task, long afterChunkId,
                                                           int queryChunkLimit) {
        var scope = access.requireCurrent(task);
        return mapper.nearestNeighbors(task.scanId(), task.spaceId(), task.embeddingProfileId(), afterChunkId,
                queryChunkLimit, task.neighborsPerSource(), scope.clearanceLevel());
    }
}
