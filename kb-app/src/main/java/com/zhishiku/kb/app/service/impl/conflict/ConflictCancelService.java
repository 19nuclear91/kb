package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.aiusage.AiObservationProperties;
import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictCommandReceiptEntity;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandType;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.enums.conflict.ConflictResultReason;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** 取消只要求当前本人身份；与结果提交共用检查行锁，禁止恢复正文读取资格。 */
@Service
@RequiredArgsConstructor
public class ConflictCancelService {
    private final ConflictAccess access;
    private final KnowledgeConflictMapper mapper;
    private final AiObservationProperties usageSettings;
    private final TransactionTemplate transactions;

    public ConflictViews.ExecutionReceipt cancel(String token, long checkId, ConflictRequests.Command command) {
        if (checkId <= 0 || command == null || command.requestId() == null) {
            throw new ConflictAccessFailure(ConflictErrorCode.VALIDATION_FAILED, 400);
        }
        return transactions.execute(transaction -> {
            var identity = access.requireOwner(token, checkId);
            var hash = ConflictCommandDigest.request(command.requestId());
            var payload = ConflictCommandDigest.text("cancel|" + identity.userId() + "|" + checkId);
            requireUpdate(mapper.lockRequest("knowledge-conflict:request:" + hash));
            var check = mapper.lockById(checkId, identity.userId());
            if (check == null) {
                throw new ConflictAccessFailure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404);
            }
            if (!identity.equals(access.currentIdentity(token))) {
                throw new ConflictAccessFailure(ConflictErrorCode.IDENTITY_INVALID, 401);
            }
            var now = OffsetDateTime.now(ZoneOffset.UTC);
            if (check.getContentExpiresAt() != null && !check.getContentExpiresAt().isAfter(now)) {
                throw new ConflictAccessFailure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404);
            }
            if (mapper.tombstone(hash) != null) {
                throw new ConflictAccessFailure(ConflictErrorCode.REQUEST_RETIRED, 409);
            }
            var receipt = mapper.commandReceipt(hash, identity.userId());
            if (receipt != null) {
                if (receipt.getCommandType() != ConflictCommandType.CANCEL || !payload.equals(receipt.getPayloadHash())
                        || !Long.valueOf(checkId).equals(receipt.getCheckId())) {
                    throw new ConflictAccessFailure(ConflictErrorCode.IDEMPOTENCY_CONFLICT, 409);
                }
                return result(command, check);
            }
            if (mapper.commandExists(hash)) {
                throw new ConflictAccessFailure(ConflictErrorCode.IDEMPOTENCY_CONFLICT, 409);
            }
            if (check.getStatus() == ConflictCheckState.PENDING || check.getStatus() == ConflictCheckState.RUNNING) {
                for (var pair : mapper.pairs(checkId)) {
                    if (pair.getStatus() != ConflictPairState.PENDING && pair.getStatus() != ConflictPairState.RUNNING) {
                        continue;
                    }
                    requireUpdate(mapper.finishPair(pair.getId(), pair.getGeneration(), pair.getStatus(),
                            ConflictPairState.CANCELLED, ConflictResultReason.CANCELLED, now, null));
                    boolean sent = pair.getSendIntentAt() != null;
                    requireUpdate(mapper.finalizeUsage(pair.getUsageId(), sent ? ConflictUsageStatus.UNKNOWN
                            : ConflictUsageStatus.NOT_INVOKED, null, null, null, now,
                            sent ? null : now.plusDays(usageSettings.getRetentionDays())));
                }
                // 提交后内部 permit 将拒绝原执行；AI 的固定周期许可停止在途生成。
                requireUpdate(mapper.updateCheckState(checkId, check.getStatus(), ConflictCheckState.CANCELLED,
                        null, now, now.plusDays(180)));
                check.setStatus(ConflictCheckState.CANCELLED);
                check.setFinishedAt(now);
            }
            receipt = new ConflictCommandReceiptEntity(null, hash, ConflictCommandType.CANCEL, payload,
                    ConflictCommandState.COMPLETED, null, Long.toString(checkId), checkId, identity.userId(), now);
            requireUpdate(mapper.insertCommandReceipt(receipt));
            return result(command, check);
        });
    }

    private static ConflictViews.ExecutionReceipt result(ConflictRequests.Command command, ConflictCheckEntity check) {
        return new ConflictViews.ExecutionReceipt(command.requestId(), check.getId().toString(), check.getStatus(), check.getFinishedAt());
    }

    private static void requireUpdate(int count) {
        if (count != 1) {
            throw new ConflictAccessFailure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
    }
}
