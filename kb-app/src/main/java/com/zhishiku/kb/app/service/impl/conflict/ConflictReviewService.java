package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.auth.service.AuditScope;
import com.zhishiku.kb.app.auth.service.IdentityAuditService;
import com.zhishiku.kb.app.domain.conflict.ConflictCommandReceiptEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictReviewEntity;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandType;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.enums.conflict.ConflictFreshness;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** 本人复核追加修订，当前资格核验先于幂等重放，审计只保留无正文操作事实。 */
@Service
@RequiredArgsConstructor
public class ConflictReviewService {
    private final ConflictAccess access;
    private final ConflictHistoryService history;
    private final KnowledgeConflictMapper mapper;
    private final IdentityAuditService audit;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;

    public ConflictViews.ReviewDetail save(String token, long checkId, long findingId, ConflictRequests.Review request) {
        long expected = validate(request);
        return transactions.execute(transaction -> {
            var identity = access.requireOwner(token, checkId);
            var hash = ConflictCommandDigest.request(request.requestId());
            requireUpdate(mapper.lockRequest("knowledge-conflict:request:" + hash));
            if (mapper.lockById(checkId, identity.userId()) == null) {
                throw failure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404);
            }
            Long pairId = mapper.findingPair(checkId, findingId);
            if (pairId == null) {
                throw failure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404);
            }
            if (mapper.lockSourceVersions(checkId, pairId).size() != 2 || mapper.lockSourceDocuments(checkId, pairId).size() != 2) {
                throw failure(ConflictErrorCode.SOURCE_UNAVAILABLE, 409);
            }
            var detail = history.detail(token, checkId);
            var pair = detail.pairs().stream().filter(row -> row.pairId().equals(pairId.toString())).findFirst()
                    .orElseThrow(() -> failure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404));
            if (pair.freshness() != ConflictFreshness.CURRENT) {
                throw failure(ConflictErrorCode.SOURCE_CHANGED, 409);
            }
            if (!pair.canReview()) {
                throw failure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 403);
            }
            var finding = pair.findings().stream().filter(row -> row.findingId().equals(Long.toString(findingId))).findFirst()
                    .orElseThrow(() -> failure(ConflictErrorCode.SOURCE_UNAVAILABLE, 409));
            String payload = digest(identity.userId(), checkId, findingId, request);
            if (mapper.tombstone(hash) != null) {
                throw failure(ConflictErrorCode.REQUEST_RETIRED, 409);
            }
            var previous = mapper.commandReceipt(hash, identity.userId());
            var revisions = mapper.reviews(findingId);
            if (previous != null) {
                if (previous.getCommandType() != ConflictCommandType.SAVE_REVIEW || !payload.equals(previous.getPayloadHash())) {
                    throw failure(ConflictErrorCode.IDEMPOTENCY_CONFLICT, 409);
                }
                return view(revisions.stream().filter(row -> hash.equals(row.getCommandHash())).findFirst()
                        .orElseThrow(() -> failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503)));
            }
            if (mapper.commandExists(hash)) {
                throw failure(ConflictErrorCode.IDEMPOTENCY_CONFLICT, 409);
            }
            long revision = revisions.stream().mapToLong(ConflictReviewEntity::getRevision).max().orElse(0);
            if (revision != expected || revision == Long.MAX_VALUE) {
                throw failure(ConflictErrorCode.REVIEW_VERSION_CONFLICT, 409);
            }
            var now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            var row = new ConflictReviewEntity(null, findingId, revision + 1, request.decision(), request.reason(), hash, now);
            requireUpdate(mapper.insertReview(row));
            audit.appendSuccess(AuditScope.KNOWLEDGE_CONFLICT_REVIEW, hash, identity.userId(), checkId, "SAVE_REVIEW", "{}", "{}");
            requireUpdate(mapper.insertCommandReceipt(new ConflictCommandReceiptEntity(null, hash, ConflictCommandType.SAVE_REVIEW,
                    payload, ConflictCommandState.COMPLETED, null, finding.findingId(), checkId, identity.userId(), now)));
            return view(row);
        });
    }

    public List<ConflictViews.ReviewDetail> history(String token, long checkId, long findingId) {
        return history.detail(token, checkId).pairs().stream().flatMap(pair -> pair.findings().stream())
                .filter(finding -> finding.findingId().equals(Long.toString(findingId))).findFirst()
                .orElseThrow(() -> failure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404)).reviews();
    }

    private static long validate(ConflictRequests.Review request) {
        if (request == null || request.requestId() == null || request.decision() == null || request.expectedRevision() == null
                || !request.expectedRevision().matches("0|[1-9][0-9]{0,18}") || request.reason() == null || request.reason().isBlank()
                || request.reason().codePointCount(0, request.reason().length()) > 2000
                || request.reason().codePoints().anyMatch(code -> code >= Character.MIN_SURROGATE && code <= Character.MAX_SURROGATE)) {
            throw failure(ConflictErrorCode.VALIDATION_FAILED, 400);
        }
        try {
            return Long.parseLong(request.expectedRevision());
        } catch (NumberFormatException invalid) {
            throw failure(ConflictErrorCode.VALIDATION_FAILED, 400);
        }
    }

    private String digest(long actor, long checkId, long findingId, ConflictRequests.Review request) {
        try {
            return ConflictCommandDigest.text(json.writeValueAsString(List.of("review", actor, checkId, findingId,
                    request.expectedRevision(), request.decision(), request.reason())));
        } catch (JsonProcessingException invalid) {
            throw failure(ConflictErrorCode.VALIDATION_FAILED, 400);
        }
    }

    private static ConflictViews.ReviewDetail view(ConflictReviewEntity row) {
        return new ConflictViews.ReviewDetail(row.getRevision().toString(), row.getDecision(), row.getReason(), row.getCreatedAt());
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
