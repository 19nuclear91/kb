package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.document.applicability.ValidityProperties;
import com.zhishiku.kb.app.document.applicability.mapper.BusinessClockMapper;
import com.zhishiku.kb.app.domain.dto.health.HealthInsightsSelection;
import com.zhishiku.kb.app.domain.vo.health.KnowledgeHealthInsightsVo;
import com.zhishiku.kb.app.knowledgegap.mapper.KnowledgeGapTopicMapper;
import com.zhishiku.kb.app.mapper.health.HealthInsightsMapper;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.app.service.health.HealthInsightsReadService;
import com.zhishiku.kb.common.api.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 单空间洞察统一使用当前管理/阅读授权和一个可复现数据库时间快照。 */
@Service
@RequiredArgsConstructor
public class HealthInsightsReadServiceImpl implements HealthInsightsReadService {
    private final HealthAccess access;
    private final HealthInsightsMapper mapper;
    private final KnowledgeGapTopicMapper topics;
    private final BusinessClockMapper clock;
    private final ValidityProperties properties;

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 6)
    public KnowledgeHealthInsightsVo read(long spaceId) {
        try (var budget = new HealthBudget()) {
            if (spaceId <= 0) {
                throw HealthFailure.invalid();
            }
            var scope = access.require(spaceId);
            var instant = clock.now();
            if (instant == null) {
                throw HealthFailure.unavailable();
            }
            var asOfDate = instant.atZoneSameInstant(properties.zoneId()).toLocalDate();
            var selection = new HealthInsightsSelection(spaceId, asOfDate, asOfDate.minusDays(89), asOfDate,
                    properties.businessTimeZone(), scope.visibleSpaceIdList(),
                    java.util.Arrays.asList(scope.principalKeys()), scope.clearanceLevel());
            String catalogRevision = HealthInsightsProjection.revision(topics.catalogRevision());
            var scoreFacts = mapper.scoreFacts(selection);
            var aggregateRows = mapper.topicAggregates(selection);
            budget.remainingMillis();
            var result = new KnowledgeHealthInsightsVo("KNOWLEDGE_HEALTH_INSIGHTS_V1", Long.toString(spaceId),
                    instant, asOfDate, properties.businessTimeZone(),
                    new KnowledgeHealthInsightsVo.DateWindow(selection.fromDate(), selection.throughDate(), 90),
                    catalogRevision, HealthInsightsProjection.score(scoreFacts),
                    HealthInsightsProjection.topics(aggregateRows));
            budget.remainingMillis();
            return result;
        } catch (HealthFailure | QueryException | ApiException expected) {
            throw expected;
        } catch (RuntimeException unavailable) {
            throw HealthFailure.unavailable();
        }
    }
}
