package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.config.AnswerCardImpactProperties;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactWork;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** 有界来源事件分析轮次；已提交的文档业务不因后台失败回滚。 */
@Service
public class AnswerCardImpactAnalysisService {
    private static final Logger log = LoggerFactory.getLogger(AnswerCardImpactAnalysisService.class);
    private final AnswerCardImpactTransaction transactions;
    private final AnswerCardImpactProperties properties;
    private final String owner = "impact-" + UUID.randomUUID();

    public AnswerCardImpactAnalysisService(AnswerCardImpactTransaction transactions, AnswerCardImpactProperties properties) {
        this.transactions = transactions;
        this.properties = properties;
    }

    String owner() {
        return owner;
    }

    public int runOnce() {
        if (properties.isInitializationEnabled()) {
            runBootstrap();
        }
        if (properties.isQualificationEnabled()) {
            try {
                for (var candidate : transactions.qualificationCandidates()) {
                    try {
                        transactions.refreshQualification(candidate);
                    } catch (RuntimeException failure) {
                        log.warn("答案卡单项资格复查暂不可用");
                    }
                }
            } catch (RuntimeException failure) {
                log.warn("答案卡待办资格复查暂不可用");
            }
        }
        if (!properties.isAnalysisEnabled()) {
            return 0;
        }
        var claimed = transactions.claim(owner);
        for (var claim : claimed) {
            if (claim.takeover()) {
                log.info("答案卡影响分析接管过期工作");
            }
            try {
                boolean finished = false;
                for (int batch = 0; batch < properties.getMaxBatchesPerWork(); batch++) {
                    finished = transactions.batch(claim, owner);
                    if (finished) {
                        break;
                    }
                }
                if (!finished) {
                    transactions.release(claim, owner);
                }
            } catch (AnswerCardImpactLeaseLost lost) {
                log.info("答案卡影响分析租约已转移");
            } catch (RuntimeException failure) {
                log.warn("答案卡影响分析批次失败，保留工作等待重试");
                try {
                    transactions.postpone(claim, owner);
                } catch (RuntimeException leaseLost) {
                    log.info("答案卡影响分析失败处理时租约已转移");
                }
            }
        }
        return claimed.size();
    }

    private void runBootstrap() {
        try {
            transactions.discoverBootstrap();
        } catch (RuntimeException failure) {
            log.warn("答案卡存量扫描发现暂不可用");
            recordBootstrapFailure(transactions::failBootstrapDiscovery);
        }
        final java.util.List<AnswerCardImpactWork.BootstrapClaim> claimed;
        try {
            claimed = transactions.claimBootstrap(owner);
        } catch (RuntimeException failure) {
            log.warn("答案卡存量扫描领取暂不可用");
            return;
        }
        for (var claim : claimed) {
            if (claim.takeover()) {
                log.info("答案卡存量扫描接管过期工作");
            }
            try {
                transactions.initializeCard(claim, owner);
            } catch (AnswerCardImpactLeaseLost lost) {
                log.info("答案卡存量扫描租约已转移");
            } catch (RuntimeException failure) {
                log.warn("答案卡存量核对失败，保留工作等待重试");
                try {
                    transactions.postponeBootstrap(claim, owner);
                } catch (RuntimeException leaseLost) {
                    log.info("答案卡存量失败处理时租约已转移");
                }
            }
        }
        try {
            transactions.summarizeBootstrap();
        } catch (RuntimeException failure) {
            log.warn("答案卡历史汇总登记暂不可用");
            recordBootstrapFailure(transactions::failBootstrapSummary);
        }
    }

    private void recordBootstrapFailure(Runnable record) {
        try {
            record.run();
        } catch (RuntimeException failure) {
            log.warn("答案卡初始化失败状态暂不可登记");
        }
    }
}
