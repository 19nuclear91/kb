package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.aiusage.AiObservationProperties;
import com.zhishiku.kb.app.config.KnowledgeConflictProperties;
import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictEvidenceEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictFindingEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.enums.conflict.ConflictResultReason;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.app.service.conflict.ConflictCheckRunner;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictAnalysisStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;

/** 发送意图和结果分别在短事务中提交，跨服务调用不持有检查行锁。 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "kb.document-conflict", name = "enabled", havingValue = "true")
public class ConflictCheckRunnerImpl implements ConflictCheckRunner, ConflictCheckSequence.PairStore {
    private final KnowledgeConflictMapper mapper;
    private final ConflictPreflightService preflight;
    private final ConflictAiClient ai;
    private final KnowledgeConflictProperties settings;
    private final AiObservationProperties usageSettings;
    private final ObjectMapper json;
    private final TransactionTemplate transactions;
    private final ConflictCheckSequence sequence = new ConflictCheckSequence();

    @Override
    public void run(long checkId) {
        sequence.run(checkId, this, this::process);
    }

    @Override
    public boolean isActive(long checkId) {
        return mapper.activeCheck(checkId);
    }

    @Override
    public List<ConflictPairEntity> pairs(long checkId) {
        return mapper.pairs(checkId);
    }

    private boolean process(long checkId, ConflictPairEntity pair) {
        Invocation invocation;
        try {
            invocation = transactions.execute(status -> begin(checkId, pair));
        } catch (ConflictAccessFailure | ConflictPreflightFailure denied) {
            return finish(checkId, pair, ConflictPairState.PENDING, rejection(denied, ConflictUsageStatus.NOT_INVOKED, null, null));
        }
        if (invocation == null) {
            return false;
        }
        if (invocation.body() == null) {
            return true;
        }
        // 没有收到可确认的响应时保留 RUNNING/UNKNOWN，由恢复流程核对；不重发。
        ConflictProtocol.Outcome outcome = ai.run(invocation.body(), invocation.deadline().toInstant());
        if (!valid(outcome)) {
            boolean known = validUsage(outcome) && outcome.usageStatus() == ConflictUsageStatus.KNOWN;
            outcome = new ConflictProtocol.Outcome(ConflictAnalysisStatus.FAILED, "OUTPUT_INVALID",
                    known ? ConflictUsageStatus.KNOWN : ConflictUsageStatus.UNKNOWN,
                    known ? outcome.promptTokens() : null, known ? outcome.completionTokens() : null, null);
        }
        try {
            return finish(checkId, pair, ConflictPairState.RUNNING, outcome);
        } catch (ConflictAccessFailure | ConflictPreflightFailure denied) {
            return finish(checkId, pair, ConflictPairState.RUNNING, rejection(denied, outcome.usageStatus(),
                    outcome.promptTokens(), outcome.completionTokens()));
        }
    }

    private Invocation begin(long checkId, ConflictPairEntity candidate) {
        var check = mapper.lockForExecution(checkId, candidate.getId());
        if (!active(check)) {
            return null;
        }
        // 检查行锁下重读第一条未结束的对，其他实例不能越过正在执行或等待确认的对。
        var next = mapper.pairs(checkId).stream().filter(pair -> pair.getFinishedAt() == null).findFirst().orElse(null);
        if (next == null || !next.getId().equals(candidate.getId()) || next.getStatus() != ConflictPairState.PENDING
                || next.getSendIntentAt() != null || !candidate.getExecutionId().equals(next.getExecutionId())
                || !candidate.getGeneration().equals(next.getGeneration())) {
            return null;
        }
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        var deadline = now.plusSeconds(settings.getPairTimeoutSeconds());
        if (deadline.isAfter(next.getDeadlineAt())) {
            deadline = next.getDeadlineAt();
        }
        var failure = "TIMEOUT";
        if (deadline.isAfter(now)) {
            var material = preflight.prepare(checkId, next.getId());
            var usage = mapper.lockUsage(next.getUsageId());
            var run = new ConflictProtocol.Run(next.getExecutionId(), next.getGeneration(), usage.getDepartmentId(),
                    deadline.toInstant(), settings.getReservationTokens(), settings.getOutputTokenLimit(), settings.getResponseBytesLimit(), material.main(), material.reference());
            byte[] body;
            try {
                body = json.writeValueAsBytes(run);
            } catch (JsonProcessingException invalid) {
                throw new IllegalStateException("比较对编码失败");
            }
            now = OffsetDateTime.now(ZoneOffset.UTC);
            if (body.length > settings.getRequestBytesLimit()) {
                failure = "INPUT_TOO_LARGE";
            } else if (deadline.isAfter(now)) {
                if (check.getStatus() == ConflictCheckState.PENDING) {
                    requireUpdate(mapper.updateCheckState(checkId, ConflictCheckState.PENDING,
                            ConflictCheckState.RUNNING, now, null, null));
                }
                requireUpdate(mapper.recordSendIntent(next.getId(), next.getGeneration(), now, deadline));
                requireUpdate(mapper.markUsageIntent(next.getUsageId(), run.reservationTokens(), UUID.randomUUID()));
                return new Invocation(body, deadline);
            }
        }
        store(check, next, new ConflictProtocol.Outcome(ConflictAnalysisStatus.UNAVAILABLE, failure,
                ConflictUsageStatus.NOT_INVOKED, null, null, null), now);
        return new Invocation(null, deadline);
    }

    private boolean finish(long checkId, ConflictPairEntity original, ConflictPairState expected,
                           ConflictProtocol.Outcome outcome) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            var check = mapper.lockForExecution(checkId, original.getId());
            var pair = mapper.pairByExecution(original.getExecutionId());
            if (check == null && pair == null && expected == ConflictPairState.RUNNING) {
                // 个人内容清理不能截断仍保留的独立结算事实；不重建检查或疑点。
                var usage = mapper.lockUsage(original.getUsageId());
                if (usage != null && usage.getExecutionFinalizedAt() != null
                        && ConflictCommandDigest.text(original.getExecutionId().toString()).equals(usage.getExecutionDigest())) {
                    confirmLateUsage(original.getUsageId(), outcome);
                }
                return false;
            }
            if (check == null || pair == null || !original.getGeneration().equals(pair.getGeneration())
                    || !original.getId().equals(pair.getId())) {
                return false;
            }
            if (pair.getFinishedAt() != null && expected == ConflictPairState.RUNNING) {
                confirmLateUsage(pair.getUsageId(), outcome);
                return false;
            }
            if (!active(check) || pair.getStatus() != expected) {
                return false;
            }
            var confirmed = outcome;
            if (confirmed.status() == ConflictAnalysisStatus.COMPLETED) {
                preflight.requireCurrentPermit(checkId, pair.getId(), pair.getExecutionId(), pair.getGeneration());
            }
            var now = OffsetDateTime.now(ZoneOffset.UTC);
            if (!pair.getDeadlineAt().isAfter(now)) {
                confirmed = new ConflictProtocol.Outcome(ConflictAnalysisStatus.FAILED, "TIMEOUT", outcome.usageStatus(),
                        outcome.promptTokens(), outcome.completionTokens(), null);
            }
            store(check, pair, confirmed, now);
            return true;
        }));
    }

    private void confirmLateUsage(UUID usageId, ConflictProtocol.Outcome outcome) {
        if (outcome.usageStatus() != ConflictUsageStatus.UNKNOWN) {
            Long total = outcome.usageStatus() == ConflictUsageStatus.KNOWN
                    ? Math.addExact(outcome.promptTokens(), outcome.completionTokens()) : null;
            mapper.confirmLateUsage(usageId, outcome.usageStatus(), outcome.promptTokens(), outcome.completionTokens(), total);
        }
    }

    private void store(ConflictCheckEntity check, ConflictPairEntity pair, ConflictProtocol.Outcome outcome, OffsetDateTime now) {
        String digest = null;
        if (outcome.result() != null) {
            saveFindings(pair, outcome.result().findings(), now);
            digest = ConflictCommandDigest.text(encode(outcome.result()));
        }
        var reason = outcome.failureCode() == null ? null : ConflictResultReason.valueOf(outcome.failureCode());
        requireUpdate(mapper.finishPair(pair.getId(), pair.getGeneration(), pair.getStatus(),
                ConflictPairState.valueOf(outcome.status().name()), reason, now, digest));
        Long total = outcome.usageStatus() == ConflictUsageStatus.KNOWN
                ? Math.addExact(outcome.promptTokens(), outcome.completionTokens()) : null;
        var retention = pair.getSendIntentAt() == null ? now.plusDays(usageSettings.getRetentionDays()) : null;
        requireUpdate(mapper.finalizeUsage(pair.getUsageId(), outcome.usageStatus(), outcome.promptTokens(),
                outcome.completionTokens(), total, now, retention));
        if (reason == ConflictResultReason.TIMEOUT) {
            for (var pending : mapper.pairs(check.getId())) {
                if (pending.getStatus() == ConflictPairState.PENDING && !pending.getId().equals(pair.getId())) {
                    requireUpdate(mapper.finishPair(pending.getId(), pending.getGeneration(), ConflictPairState.PENDING,
                            ConflictPairState.UNAVAILABLE, ConflictResultReason.TIMEOUT, now, null));
                    requireUpdate(mapper.finalizeUsage(pending.getUsageId(), ConflictUsageStatus.NOT_INVOKED, null, null, null,
                            now, now.plusDays(usageSettings.getRetentionDays())));
                }
            }
        }
        var remaining = mapper.pairs(check.getId());
        if (remaining.stream().noneMatch(row -> row.getFinishedAt() == null)) {
            var allDone = remaining.stream().allMatch(row -> row.getStatus() == ConflictPairState.COMPLETED);
            requireUpdate(mapper.updateCheckState(check.getId(), check.getStatus(),
                    allDone ? ConflictCheckState.COMPLETED : ConflictCheckState.INCOMPLETE, null, now, now.plusDays(180)));
        }
    }

    private void saveFindings(ConflictPairEntity pair, List<ConflictProtocol.Finding> findings, OffsetDateTime now) {
        if (findings.isEmpty()) {
            return;
        }
        var sources = new EnumMap<ConflictSourceRole, Long>(ConflictSourceRole.class);
        for (var source : mapper.sources(pair.getCheckId())) {
            if (source.getRole() == ConflictSourceRole.MAIN || source.getId().equals(pair.getReferenceSourceId())) {
                sources.put(source.getRole(), source.getId());
            }
        }
        for (int index = 0; index < findings.size(); index++) {
            var value = findings.get(index);
            var finding = new ConflictFindingEntity(null, pair.getId(), index, value.type(), value.subject(),
                    value.mainStatement(), value.referenceStatement(), value.mainRawValue(), value.referenceRawValue(),
                    value.mainUnit(), value.referenceUnit(), value.mainComparator(), value.referenceComparator(),
                    encode(value.conditions()), value.reason(), encode(value.needsReview()), now);
            requireUpdate(mapper.insertFinding(finding));
            for (var evidence : value.evidence()) {
                var row = new ConflictEvidenceEntity(null, finding.getId(), sources.get(evidence.side()), evidence.side(),
                        evidence.blockIndex(), evidence.field(), evidence.row(), evidence.column(), evidence.startCodePoint(),
                        evidence.endCodePoint(), evidence.quote());
                requireUpdate(mapper.insertEvidence(row));
            }
        }
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("冲突检查结果编码失败");
        }
    }

    private boolean valid(ConflictProtocol.Outcome value) {
        if (!validUsage(value) || value.status() == null) {
            return false;
        }
        if (value.status() == ConflictAnalysisStatus.COMPLETED) {
            return value.usageStatus() != ConflictUsageStatus.NOT_INVOKED && value.failureCode() == null
                    && value.result() != null && value.result().findings() != null
                    && value.result().findings().size() <= settings.getFindingLimit();
        }
        if (value.result() != null || value.failureCode() == null) {
            return false;
        }
        try {
            ConflictResultReason.valueOf(value.failureCode());
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static boolean validUsage(ConflictProtocol.Outcome value) {
        if (value == null || value.usageStatus() == null) {
            return false;
        }
        if (value.usageStatus() == ConflictUsageStatus.KNOWN) {
            return value.promptTokens() != null && value.completionTokens() != null && value.promptTokens() >= 0
                    && value.completionTokens() >= 0 && value.promptTokens() <= Long.MAX_VALUE - value.completionTokens();
        }
        return value.promptTokens() == null && value.completionTokens() == null;
    }

    private static ConflictProtocol.Outcome rejection(RuntimeException failure, ConflictUsageStatus usage, Long prompt, Long completion) {
        boolean dependency = failure instanceof ConflictPreflightFailure pre && pre.reason() == ConflictPreflightFailure.Reason.DEPENDENCY_UNAVAILABLE
                || failure instanceof ConflictAccessFailure access && access.errorCode() == ConflictErrorCode.DEPENDENCY_UNAVAILABLE;
        return new ConflictProtocol.Outcome(ConflictAnalysisStatus.FAILED,
                dependency ? "DEPENDENCY_UNAVAILABLE" : "SOURCE_CHANGED_DURING_EXECUTION", usage, prompt, completion, null);
    }

    private static boolean active(ConflictCheckEntity check) {
        return check != null && (check.getStatus() == ConflictCheckState.PENDING || check.getStatus() == ConflictCheckState.RUNNING);
    }

    private static void requireUpdate(int count) {
        if (count != 1) {
            throw new IllegalStateException("冲突检查执行状态未确认");
        }
    }

    private record Invocation(
            byte[] body,
            OffsetDateTime deadline
    ) {
    }
}
