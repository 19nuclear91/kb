package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.config.KnowledgeConflictProperties;
import com.zhishiku.kb.app.domain.dto.conflict.ConflictCandidateRow;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandState;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.app.query.QueryCursor;
import com.zhishiku.kb.app.query.QueryParameters;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import com.zhishiku.kb.common.security.IdentityException;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** 创建前的合格资料选择以及创建后的原意图核对。 */
@Service
public class ConflictAdmissionQueries {
    private static final String CANDIDATE_CURSOR = "conflict-candidates";
    private final ConflictAccess access;
    private final KnowledgeConflictMapper mapper;
    private final PermissionService permissions;
    private final KnowledgeConflictProperties properties;

    public ConflictAdmissionQueries(ConflictAccess access, KnowledgeConflictMapper mapper,
                                    PermissionService permissions, KnowledgeConflictProperties properties) {
        this.access = access;
        this.mapper = mapper;
        this.permissions = permissions;
        this.properties = properties;
    }

    public ConflictViews.CandidatePage candidates(String token, ConflictRequests.CandidateQuery query) {
        var identity = access.currentIdentity(token);
        if (!properties.isEnabled()) {
            throw new ConflictAccessFailure(ConflictErrorCode.FEATURE_DISABLED, 503);
        }
        var filters = QueryParameters.filters("actor", identity.userId(), "epoch", identity.authEpoch(),
                "role", query.role(), "keyword", query.keyword(), "limit", query.limit());
        var cursor = QueryCursor.decode(query.cursor(), CANDIDATE_CURSOR);
        if (cursor != null) {
            cursor.verify(CANDIDATE_CURSOR, filters);
        }
        var principal = permissions.principalOf(identity.userId());
        try {
            principal.requireEnabled();
        } catch (IdentityException invalid) {
            throw new ConflictAccessFailure(ConflictErrorCode.IDENTITY_INVALID, invalid.httpStatus());
        }
        var scope = permissions.resolve(principal, PermissionService.PERM_VIEW);
        if (scope.seesNothing()) {
            return new ConflictViews.CandidatePage(List.of(), false, null);
        }
        var rows = mapper.candidates(Arrays.asList(scope.principalKeys()), scope.clearanceLevel(),
                query.role() == ConflictSourceRole.MAIN, QueryParameters.like(query.keyword()),
                cursor == null ? null : cursor.id(), query.limit() + 1);
        boolean more = rows.size() > query.limit();
        var page = rows.stream().limit(query.limit()).map(ConflictAdmissionQueries::candidate).toList();
        String next = more ? QueryCursor.encode(CANDIDATE_CURSOR, filters, rows.get(query.limit() - 1).documentId())
                : null;
        return new ConflictViews.CandidatePage(page, more, next);
    }

    public ConflictViews.Candidate fixedCandidate(String token, ConflictSourceRole role, long documentId,
                                                   long versionId) {
        var identity = access.currentIdentity(token);
        if (!properties.isEnabled()) {
            throw new ConflictAccessFailure(ConflictErrorCode.FEATURE_DISABLED, 503);
        }
        if (role == null || documentId <= 0 || versionId <= 0) {
            throw new ConflictAccessFailure(ConflictErrorCode.VALIDATION_FAILED, 400);
        }
        var principal = permissions.principalOf(identity.userId());
        try {
            principal.requireEnabled();
        } catch (IdentityException invalid) {
            throw new ConflictAccessFailure(ConflictErrorCode.IDENTITY_INVALID, invalid.httpStatus());
        }
        var scope = permissions.resolve(principal, PermissionService.PERM_VIEW);
        if (scope.seesNothing()) {
            throw inaccessibleFixedCandidate();
        }
        ConflictCandidateRow row;
        try {
            row = mapper.candidateByIdentity(Arrays.asList(scope.principalKeys()), scope.clearanceLevel(),
                    role == ConflictSourceRole.MAIN, documentId, versionId);
        } catch (RuntimeException unavailable) {
            throw new ConflictAccessFailure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
        if (row == null) {
            throw inaccessibleFixedCandidate();
        }
        if (row.documentId() != documentId || row.versionId() != versionId) {
            throw new ConflictAccessFailure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
        return candidate(row);
    }

    public ConflictViews.CommandReceipt command(String token, UUID requestId) {
        var identity = access.currentIdentity(token);
        var hash = ConflictCommandDigest.request(requestId);
        var tombstone = mapper.tombstone(hash);
        if (tombstone != null && tombstone.getRequestType() == com.zhishiku.kb.app.enums.conflict.ConflictCommandType.DELETE_CONTENT) {
            return new ConflictViews.CommandReceipt(requestId, tombstone.getRequestType(), ConflictCommandState.CONTENT_ERASED,
                    null, tombstone.getClearedAt());
        }
        var receipt = mapper.liveCommandReceipt(hash, identity.userId());
        if (receipt == null) {
            throw new ConflictAccessFailure(ConflictErrorCode.REQUEST_NOT_FOUND, 404);
        }
        return new ConflictViews.CommandReceipt(requestId, receipt.getCommandType(), receipt.getState(),
                receipt.getResultCode(), receipt.getState() == ConflictCommandState.ACCEPTED
                        ? null : receipt.getCreatedAt());
    }

    private static ConflictViews.Candidate candidate(ConflictCandidateRow row) {
        return new ConflictViews.Candidate(Long.toString(row.documentId()), row.title(), row.spaceName(),
                Long.toString(row.versionId()), row.versionNo(), Long.toString(row.applicabilityRevision()),
                row.applicabilityKind(), row.effectiveFrom(), row.effectiveUntil());
    }

    private static ConflictAccessFailure inaccessibleFixedCandidate() {
        return new ConflictAccessFailure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404);
    }
}
