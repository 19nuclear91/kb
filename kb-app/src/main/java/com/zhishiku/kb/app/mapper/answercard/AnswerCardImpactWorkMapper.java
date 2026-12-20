package com.zhishiku.kb.app.mapper.answercard;

import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactWork;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;

/** 实时答案卡依据分析租约及候选分页持久化。 */
@Mapper
public interface AnswerCardImpactWorkMapper {
    List<AnswerCardImpactWork.Claim> claim(
            @Param("owner")
            String owner,
            @Param("limit")
            int limit,
            @Param("leaseSeconds")
            int leaseSeconds
    );

    int discoverBootstrap(
            @Param("limit")
            int limit
    );

    List<AnswerCardImpactWork.BootstrapClaim> claimBootstrap(
            @Param("owner")
            String owner,
            @Param("limit")
            int limit,
            @Param("leaseSeconds")
            int leaseSeconds
    );

    Long lockBootstrapClaim(
            @Param("workId")
            long workId,
            @Param("cardId")
            long cardId,
            @Param("owner")
            String owner,
            @Param("claimToken")
            long claimToken
    );

    int initializeCard(
            @Param("cardId")
            long cardId
    );

    int finishBootstrapCard(
            @Param("workId")
            long workId,
            @Param("cardId")
            long cardId,
            @Param("owner")
            String owner,
            @Param("claimToken")
            long claimToken
    );

    Long lockBootstrapState();

    int advanceBootstrapPhase();

    int failBootstrapDiscovery();

    int failBootstrapSummary();

    int summarizeBootstrap(
            @Param("limit")
            int limit
    );

    List<AnswerCardImpactWork.DeliveryClaim> claimDeliveries(
            @Param("owner")
            String owner,
            @Param("limit")
            int limit,
            @Param("leaseSeconds")
            int leaseSeconds
    );

    int lockDeliveryTarget(
            @Param("deliveryId")
            java.util.UUID deliveryId,
            @Param("owner")
            String owner,
            @Param("claimToken")
            long claimToken
    );

    int dispatchDelivery(
            @Param("deliveryId")
            java.util.UUID deliveryId,
            @Param("owner")
            String owner,
            @Param("claimToken")
            long claimToken
    );

    int postponeDelivery(
            @Param("deliveryId")
            java.util.UUID deliveryId,
            @Param("owner")
            String owner,
            @Param("claimToken")
            long claimToken,
            @Param("delaySeconds")
            int delaySeconds
    );

    List<AnswerCardImpactWork.Candidate> qualificationCandidates(
            @Param("limit")
            int limit,
            @Param("intervalSeconds")
            int intervalSeconds
    );

    int refreshBlocker(
            @Param("cardId")
            long cardId,
            @Param("baseRevisionId")
            long baseRevisionId
    );

    int registerReassignmentBatch(
            @Param("cardId")
            long cardId,
            @Param("baseRevisionId")
            long baseRevisionId,
            @Param("limit")
            int limit
    );

    AnswerCardImpactWork.Backlog backlog();

    int releaseBootstrap(
            @Param("workId")
            long workId,
            @Param("cardId")
            long cardId,
            @Param("owner")
            String owner,
            @Param("claimToken")
            long claimToken
    );

    int postponeBootstrap(
            @Param("workId")
            long workId,
            @Param("cardId")
            long cardId,
            @Param("owner")
            String owner,
            @Param("claimToken")
            long claimToken,
            @Param("delaySeconds")
            int delaySeconds
    );

    Long lockClaim(
            @Param("workId")
            long workId,
            @Param("eventPosition")
            long eventPosition,
            @Param("owner")
            String owner,
            @Param("claimToken")
            long claimToken
    );

    AnswerCardImpactWork.SourceEvent event(
            @Param("eventPosition")
            long eventPosition
    );

    List<AnswerCardImpactWork.Candidate> candidates(
            @Param("eventPosition")
            long eventPosition,
            @Param("afterRevisionId")
            long afterRevisionId,
            @Param("limit")
            int limit
    );

    int merge(
            @Param("event")
            AnswerCardImpactWork.Event event
    );

    int queueReview(
            @Param("cardId")
            long cardId,
            @Param("baseRevisionId")
            long baseRevisionId
    );

    int advance(
            @Param("workId")
            long workId,
            @Param("owner")
            String owner,
            @Param("claimToken")
            long claimToken,
            @Param("afterRevisionId")
            long afterRevisionId,
            @Param("finished")
            boolean finished,
            @Param("leaseSeconds")
            int leaseSeconds
    );

    int release(
            @Param("workId")
            long workId,
            @Param("owner")
            String owner,
            @Param("claimToken")
            long claimToken
    );

    int postpone(
            @Param("workId")
            long workId,
            @Param("owner")
            String owner,
            @Param("claimToken")
            long claimToken,
            @Param("delaySeconds")
            int delaySeconds
    );
}
