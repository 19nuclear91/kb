package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.aiusage.AiObservationProperties;
import com.zhishiku.kb.app.domain.conflict.ConflictRequestTombstoneEntity;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandType;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.enums.conflict.ConflictTombstoneState;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.enums.conflict.ConflictSettlementStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** 内容与结算独立清理；永久墓碑仅保存请求摘要、类型、清理状态与时间。 */
@Service
@RequiredArgsConstructor
public class ConflictContentService {
    private final ConflictAccess access;
    private final KnowledgeConflictMapper mapper;
    private final TransactionTemplate transactions;
    private final AiObservationProperties usageSettings;

    public ConflictViews.CommandReceipt delete(String token, long checkId, ConflictRequests.Command command) {
        if (command == null || command.requestId() == null || checkId <= 0) {
            throw failure(ConflictErrorCode.VALIDATION_FAILED, 400);
        }
        return transactions.execute(transaction -> {
            var identity = access.currentIdentity(token);
            var hash = ConflictCommandDigest.request(command.requestId());
            requireUpdate(mapper.lockRequest("knowledge-conflict:request:" + hash));
            var tombstone = mapper.tombstone(hash);
            if (tombstone != null) {
                if (tombstone.getRequestType() != ConflictCommandType.DELETE_CONTENT) {
                    throw failure(ConflictErrorCode.REQUEST_RETIRED, 409);
                }
                return receipt(command, tombstone.getClearedAt());
            }
            var check = mapper.lockById(checkId, identity.userId());
            if (check == null) {
                throw failure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404);
            }
            if (!identity.equals(access.currentIdentity(token))) {
                throw failure(ConflictErrorCode.IDENTITY_INVALID, 401);
            }
            if (!terminal(check)) {
                throw failure(ConflictErrorCode.CHECK_NOT_TERMINAL, 409);
            }
            if (mapper.commandExists(hash)) {
                throw failure(ConflictErrorCode.IDEMPOTENCY_CONFLICT, 409);
            }
            var usages = mapper.usagesByCheckForUpdate(checkId);
            if (usages.isEmpty() || usages.stream().anyMatch(row -> row.getSettlementStatus() != ConflictSettlementStatus.SETTLED
                    && row.getSettlementStatus() != ConflictSettlementStatus.NOT_REQUIRED)) {
                throw failure(ConflictErrorCode.SETTLEMENT_PENDING, 409);
            }
            var now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            tombstone(check.getCreateRequestHash(), ConflictCommandType.CREATE, now);
            tombstone(hash, ConflictCommandType.DELETE_CONTENT, now);
            requireUpdate(mapper.deleteSettledContent(checkId, identity.userId()));
            return receipt(command, now);
        });
    }

    public void expireBatch() {
        transactions.executeWithoutResult(transaction -> {
            var now = OffsetDateTime.now(ZoneOffset.UTC);
            mapper.initializeUsageRetention(usageSettings.getRetentionDays(), 20);
            for (var check : mapper.expiredContent(now, 20)) {
                if (!terminal(check) || check.getContentExpiresAt() == null || check.getContentExpiresAt().isAfter(now)) {
                    continue;
                }
                // 不读取或等待结算；用量行独立保留，外键仅限制用量先于个人内容被删除。
                tombstone(check.getCreateRequestHash(), ConflictCommandType.CREATE, now);
                requireUpdate(mapper.deleteExpiredContent(check.getId(), now));
            }
            for (var usage : mapper.expiredUsage(now, 20)) {
                requireUpdate(mapper.deleteExpiredUsage(usage.getUsageId(), now));
            }
        });
    }

    private void tombstone(String hash, ConflictCommandType type, OffsetDateTime now) {
        requireUpdate(mapper.insertTombstone(new ConflictRequestTombstoneEntity(hash, type, ConflictTombstoneState.CONTENT_ERASED, now)));
    }

    private static boolean terminal(ConflictCheckEntity check) {
        return check.getStatus() == ConflictCheckState.COMPLETED || check.getStatus() == ConflictCheckState.INCOMPLETE
                || check.getStatus() == ConflictCheckState.CANCELLED;
    }

    private static ConflictViews.CommandReceipt receipt(ConflictRequests.Command command, OffsetDateTime cleared) {
        return new ConflictViews.CommandReceipt(command.requestId(), ConflictCommandType.DELETE_CONTENT, ConflictCommandState.CONTENT_ERASED, null, cleared);
    }

    private static void requireUpdate(int count) {
        if (count != 1) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
    }

    private static ConflictAccessFailure failure(ConflictErrorCode code, int status) {
        return new ConflictAccessFailure(code, status);
    }
}
