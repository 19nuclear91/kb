package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.config.AnswerCardImpactProperties;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactWork;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardImpactWorkMapper;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

/** 分析队列的短事务边界；卡片按标识升序锁定，明细与游标同事务提交。 */
@Service
@Transactional(timeout = 10)
public class AnswerCardImpactTransaction {
    private final AnswerCardImpactWorkMapper works;
    private final AnswerCardMapper cards;
    private final AnswerCardImpactProperties properties;

    public AnswerCardImpactTransaction(AnswerCardImpactWorkMapper works, AnswerCardMapper cards,
                                       AnswerCardImpactProperties properties) {
        this.works = works;
        this.cards = cards;
        this.properties = properties;
    }

    public List<AnswerCardImpactWork.Claim> claim(String owner) {
        var claimed = works.claim(owner, properties.getClaimLimit(), properties.getLeaseSeconds());
        if (claimed == null || claimed.size() > properties.getClaimLimit()) {
            throw new IllegalStateException("答案卡影响工作领取不可用");
        }
        return claimed;
    }

    public int discoverBootstrap() {
        int discovered = works.discoverBootstrap(properties.getCandidateBatchSize());
        if (discovered < 0 || discovered > properties.getCandidateBatchSize()) {
            throw new IllegalStateException("答案卡存量发现结果不可用");
        }
        advanceBootstrapPhase();
        return discovered;
    }

    public List<AnswerCardImpactWork.BootstrapClaim> claimBootstrap(String owner) {
        var claimed = works.claimBootstrap(owner, properties.getClaimLimit(), properties.getLeaseSeconds());
        if (claimed == null || claimed.size() > properties.getClaimLimit()) {
            throw new IllegalStateException("答案卡存量工作领取不可用");
        }
        return claimed;
    }

    public int summarizeBootstrap() {
        int members = works.summarizeBootstrap(properties.getCandidateBatchSize());
        if (members < 0 || members > properties.getCandidateBatchSize()) {
            throw new IllegalStateException("答案卡初始化汇总成员登记结果不可用");
        }
        return members;
    }

    public void failBootstrapDiscovery() {
        requireOptionalProgress(works.failBootstrapDiscovery());
    }

    public void failBootstrapSummary() {
        requireOptionalProgress(works.failBootstrapSummary());
    }

    public List<AnswerCardImpactWork.Candidate> qualificationCandidates() {
        var candidates = works.qualificationCandidates(properties.getQualificationLimit(),
                properties.getQualificationIntervalSeconds());
        if (candidates == null || candidates.size() > properties.getQualificationLimit()) {
            throw new IllegalStateException("答案卡待办资格候选不可用");
        }
        return candidates;
    }

    public int refreshQualification(AnswerCardImpactWork.Candidate candidate) {
        var card = cards.lockCard(candidate.cardId());
        if (card == null || card.id() != candidate.cardId()) {
            throw new IllegalStateException("答案卡待办资格目标不可用");
        }
        int changed = works.refreshBlocker(candidate.cardId(), candidate.baseRevisionId());
        if (changed < 0 || changed > 1) {
            throw new IllegalStateException("答案卡待办资格检查结果不可用");
        }
        if (changed == 0) {
            return 0;
        }
        works.queueReview(candidate.cardId(), candidate.baseRevisionId());
        int reassigned = works.registerReassignmentBatch(candidate.cardId(), candidate.baseRevisionId(),
                properties.getQualificationLimit());
        if (reassigned < 0 || reassigned > 1) {
            throw new IllegalStateException("答案卡改派提醒登记结果不可用");
        }
        return changed;
    }

    public void initializeCard(AnswerCardImpactWork.BootstrapClaim claim, String owner) {
        Long locked = works.lockBootstrapClaim(claim.workId(), claim.cardId(), owner, claim.claimToken());
        if (locked == null || locked != claim.workId()) {
            throw new AnswerCardImpactLeaseLost();
        }
        var card = cards.lockCard(claim.cardId());
        if (card == null || card.id() != claim.cardId()) {
            throw new IllegalStateException("答案卡存量目标不可用");
        }
        int snapshots = works.initializeCard(card.id());
        if (snapshots < 0 || snapshots > 10) {
            throw new IllegalStateException("答案卡存量差异结果不可用");
        }
        requireProgress(works.finishBootstrapCard(claim.workId(), claim.cardId(), owner, claim.claimToken()));
        advanceBootstrapPhase();
    }

    public void releaseBootstrap(AnswerCardImpactWork.BootstrapClaim claim, String owner) {
        requireProgress(works.releaseBootstrap(claim.workId(), claim.cardId(), owner, claim.claimToken()));
    }

    public void postponeBootstrap(AnswerCardImpactWork.BootstrapClaim claim, String owner) {
        requireProgress(works.postponeBootstrap(claim.workId(), claim.cardId(), owner, claim.claimToken(),
                properties.backoffSeconds(claim.attempts())));
    }

    public boolean batch(AnswerCardImpactWork.Claim claim, String owner) {
        Long cursor = works.lockClaim(claim.workId(), claim.eventPosition(), owner, claim.claimToken());
        if (cursor == null || cursor < claim.afterRevisionId()) {
            throw new AnswerCardImpactLeaseLost();
        }
        var event = works.event(claim.eventPosition());
        if (event == null || event.eventPosition() != claim.eventPosition()
                || event.documentId() <= 0 || event.targetVersionId() <= 0 || event.applicability() < 0
                || event.occurredAt() == null || !List.of("PUBLICATION", "APPLICABILITY").contains(event.kind())
                || ("APPLICABILITY".equals(event.kind()) && event.applicability() == 0)) {
            throw new IllegalStateException("答案卡来源事件事实不可用");
        }
        var candidates = works.candidates(claim.eventPosition(), cursor, properties.getCandidateBatchSize());
        if (candidates == null || candidates.size() > properties.getCandidateBatchSize()) {
            throw new IllegalStateException("答案卡来源候选读取不可用");
        }
        long next = cursor;
        var cardIds = new HashSet<Long>();
        for (var candidate : candidates) {
            if (candidate.baseRevisionId() <= next || candidate.cardId() <= 0 || !cardIds.add(candidate.cardId())) {
                throw new IllegalStateException("答案卡来源候选顺序不可用");
            }
            next = candidate.baseRevisionId();
        }
        // 修订顺序决定续页起点，卡片顺序只决定锁序，两者可能完全相反。
        var lockOrder = candidates.stream().sorted(Comparator.comparingLong(AnswerCardImpactWork.Candidate::cardId)).toList();
        for (var candidate : lockOrder) {
            var lockedCard = cards.lockCard(candidate.cardId());
            if (lockedCard == null || lockedCard.id() != candidate.cardId()) {
                throw new IllegalStateException("答案卡锁定结果不一致");
            }
            int baselineChanges = works.initializeCard(candidate.cardId());
            if (baselineChanges < 0 || baselineChanges > 10) {
                throw new IllegalStateException("答案卡存量差异结果不可用");
            }
            int changed = works.merge(new AnswerCardImpactWork.Event(event.eventPosition(), candidate.cardId(),
                    candidate.baseRevisionId(), event.targetVersionId(), event.applicability(), event.kind(), event.occurredAt()));
            if (changed < 0 || changed > 1) {
                throw new IllegalStateException("答案卡来源明细写入结果不一致");
            }
            if (changed == 1 && Long.valueOf(candidate.baseRevisionId()).equals(lockedCard.publishedRevisionId())) {
                int queued = works.queueReview(candidate.cardId(), candidate.baseRevisionId());
                if (queued < 0 || queued > 1) {
                    throw new IllegalStateException("答案卡复核提醒工作登记结果不可用");
                }
            }
        }
        boolean finished = candidates.size() < properties.getCandidateBatchSize();
        requireProgress(works.advance(claim.workId(), owner, claim.claimToken(), next, finished,
                properties.getLeaseSeconds()));
        return finished;
    }

    public void release(AnswerCardImpactWork.Claim claim, String owner) {
        requireProgress(works.release(claim.workId(), owner, claim.claimToken()));
    }

    public void postpone(AnswerCardImpactWork.Claim claim, String owner) {
        requireProgress(works.postpone(claim.workId(), owner, claim.claimToken(),
                properties.backoffSeconds(claim.attempts())));
    }

    private static void requireProgress(int affected) {
        if (affected != 1) {
            throw new AnswerCardImpactLeaseLost();
        }
    }

    private static void requireOptionalProgress(int affected) {
        if (affected < 0 || affected > 1) {
            throw new IllegalStateException("答案卡初始化失败登记结果不可用");
        }
    }

    private void advanceBootstrapPhase() {
        Long state = works.lockBootstrapState();
        if (state == null || state != 1) {
            throw new IllegalStateException("答案卡初始化批次不可用");
        }
        works.advanceBootstrapPhase();
    }
}
