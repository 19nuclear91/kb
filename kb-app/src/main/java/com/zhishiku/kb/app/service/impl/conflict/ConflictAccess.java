package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.auth.service.EpochSessionService;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.document.applicability.mapper.ApplicabilityMapper;
import com.zhishiku.kb.app.document.applicability.model.ApplicabilityRow;
import com.zhishiku.kb.app.document.applicability.model.UntilKind;
import com.zhishiku.kb.app.document.model.DocumentSummary;
import com.zhishiku.kb.app.document.metadata.service.MetadataAccess;
import com.zhishiku.kb.app.document.metadata.service.MetadataException;
import com.zhishiku.kb.app.document.service.DocumentVersionAccessService;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.api.ApiException;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import com.zhishiku.kb.common.review.VersionAccessPurpose;
import com.zhishiku.kb.common.security.IdentityException;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 复核当前身份、固定版本、适用期修订及本人检查归属。 */
@Service
public class ConflictAccess {
    private final EpochSessionService sessions;
    private final PermissionService permissions;
    private final MetadataAccess metadata;
    private final DocumentVersionAccessService versions;
    private final ApplicabilityMapper applicability;
    private final KnowledgeConflictMapper checks;
    private final SqlSessionTemplate sqlSession;

    public ConflictAccess(EpochSessionService sessions, PermissionService permissions, MetadataAccess metadata,
                          DocumentVersionAccessService versions, ApplicabilityMapper applicability,
                          KnowledgeConflictMapper checks, SqlSessionTemplate sqlSession) {
        this.sessions = sessions;
        this.permissions = permissions;
        this.metadata = metadata;
        this.versions = versions;
        this.applicability = applicability;
        this.checks = checks;
        this.sqlSession = sqlSession;
    }

    public CurrentIdentity currentIdentity(String token) {
        try {
            sqlSession.clearCache();
            var session = sessions.check(token);
            if (session.mustChangePassword()) {
                throw IdentityException.passwordChangeRequired("请先修改密码");
            }
            if (session.userId() <= 0 || session.authEpoch() <= 0) {
                throw IdentityException.unauthorized("请重新登录");
            }
            return new CurrentIdentity(session.userId(), session.authEpoch());
        } catch (IdentityException invalid) {
            throw new ConflictAccessFailure(ConflictErrorCode.IDENTITY_INVALID, invalid.httpStatus());
        } catch (ApiException unavailable) {
            throw failure(unavailable.httpStatus() == 401 || unavailable.httpStatus() == 403
                    ? ConflictErrorCode.IDENTITY_INVALID : ConflictErrorCode.DEPENDENCY_UNAVAILABLE,
                    unavailable.httpStatus());
        }
    }

    /** 内部许可根据持久化代次重核本人身份，不接受或延长原始会话令牌。 */
    public CurrentIdentity requireExecutionIdentity(long ownerUserId, long ownerAuthEpoch) {
        try {
            sqlSession.clearCache();
            if (!sessions.executionIdentityCurrent(ownerUserId, ownerAuthEpoch)) {
                throw new ConflictAccessFailure(ConflictErrorCode.IDENTITY_INVALID, 401);
            }
            permissions.principalOf(ownerUserId).requireEnabled();
            return new CurrentIdentity(ownerUserId, ownerAuthEpoch);
        } catch (ConflictAccessFailure denied) {
            throw denied;
        } catch (IdentityException invalid) {
            throw new ConflictAccessFailure(ConflictErrorCode.IDENTITY_INVALID, invalid.httpStatus());
        } catch (ApiException unavailable) {
            throw failure(unavailable.httpStatus() == 401 || unavailable.httpStatus() == 403
                    ? ConflictErrorCode.IDENTITY_INVALID : ConflictErrorCode.DEPENDENCY_UNAVAILABLE,
                    unavailable.httpStatus());
        }
    }

    /** 创建时分别要求主文档 view/edit 和每份参考的当前 view；空间 ID 不作相等约束。 */
    public List<AuthorizedSource> authorizeCreate(String token, SourceRequest main, List<SourceRequest> references) {
        return authorizeCreate(currentIdentity(token), main, references);
    }

    public List<AuthorizedSource> authorizeCreate(CurrentIdentity identity, SourceRequest main,
                                                  List<SourceRequest> references) {
        validateSources(main, references);
        PermissionService.PrincipalHandle principal;
        try {
            principal = permissions.principalOf(identity.userId());
            principal.requireEnabled();
        } catch (IdentityException invalid) {
            throw new ConflictAccessFailure(ConflictErrorCode.IDENTITY_INVALID, invalid.httpStatus());
        } catch (ApiException unavailable) {
            throw failure(unavailable.httpStatus() == 401 || unavailable.httpStatus() == 403
                    ? ConflictErrorCode.IDENTITY_INVALID : ConflictErrorCode.DEPENDENCY_UNAVAILABLE,
                    unavailable.httpStatus());
        }

        List<AuthorizedSource> authorized = new ArrayList<>(references.size() + 1);
        authorized.add(authorizePublishedSource(principal, identity.userId(), main, ConflictSourceRole.MAIN, 0, true));
        for (int index = 0; index < references.size(); index++) {
            authorized.add(authorizePublishedSource(principal, identity.userId(), references.get(index),
                    ConflictSourceRole.REFERENCE, index, false));
        }
        return List.copyOf(authorized);
    }

    /** 不存在与非本人记录统一隐藏；仅取消流程应只使用此身份及归属检查。 */
    public CurrentIdentity requireOwner(String token, long checkId) {
        CurrentIdentity identity = currentIdentity(token);
        if (checkId <= 0) {
            throw failure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404);
        }
        try {
            if (!checks.ownerExists(checkId, identity.userId())) {
                throw failure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404);
            }
        } catch (ConflictAccessFailure denied) {
            throw denied;
        } catch (RuntimeException unavailable) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
        return identity;
    }

    private AuthorizedSource authorizePublishedSource(PermissionService.PrincipalHandle principal, long actorId,
                                                       SourceRequest source, ConflictSourceRole role, int ordinal,
                                                       boolean requireEdit) {
        MetadataAccess.Editable accessible;
        try {
            accessible = metadata.document(principal, source.documentId(), requireEdit);
        } catch (MetadataException denied) {
            throw mapMetadataFailure(denied);
        } catch (RuntimeException unavailable) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
        if (accessible == null) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
        DocumentSummary document = accessible.document();
        if (document == null || document.getSpaceId() == null) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
        Long currentVersionId = document.getCurrentVersionId();
        if (currentVersionId == null) {
            throw failure(ConflictErrorCode.NO_PUBLISHED_VERSION, 409);
        }
        if (currentVersionId != source.versionId()) {
            throw failure(ConflictErrorCode.SOURCE_CHANGED, 409);
        }

        SourceKey key = new SourceKey(source.documentId(), source.versionId());
        Set<SourceKey> visible;
        try {
            visible = versions.visible(principal, Set.of(key), VersionAccessPurpose.CONFLICT_SOURCE);
        } catch (ApiException unavailable) {
            throw failure(unavailable.httpStatus() == 503 ? ConflictErrorCode.DEPENDENCY_UNAVAILABLE
                    : ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, unavailable.httpStatus());
        } catch (RuntimeException unavailable) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
        if (visible == null || !visible.contains(key)) {
            throw failure(ConflictErrorCode.SOURCE_UNAVAILABLE, 409);
        }

        ApplicabilityRow declaration;
        try {
            declaration = applicability.get(source.documentId(), source.versionId());
        } catch (RuntimeException unavailable) {
            throw failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
        }
        if (declaration == null || declaration.documentId() != source.documentId()
                || declaration.versionId() != source.versionId() || !declaration.current()) {
            throw failure(ConflictErrorCode.SOURCE_UNAVAILABLE, 409);
        }
        if (declaration.applicabilityVersion() != source.applicabilityRevision()) {
            throw failure(ConflictErrorCode.SOURCE_CHANGED, 409);
        }
        return new AuthorizedSource(actorId, role, ordinal, source.documentId(), source.versionId(),
                document.getSpaceId(), declaration.applicabilityVersion(), declaration.untilKind(),
                declaration.effectiveFrom(), declaration.effectiveUntil());
    }

    private static void validateSources(SourceRequest main, List<SourceRequest> references) {
        if (main == null || references == null || references.isEmpty()) {
            throw failure(ConflictErrorCode.VALIDATION_FAILED, 400);
        }
        if (references.size() > 5) {
            throw failure(ConflictErrorCode.REFERENCE_LIMIT_EXCEEDED, 400);
        }
        if (!valid(main) || references.stream().anyMatch(reference -> !valid(reference))) {
            throw failure(ConflictErrorCode.VALIDATION_FAILED, 400);
        }
        Set<Long> documentIds = new HashSet<>();
        documentIds.add(main.documentId());
        for (SourceRequest reference : references) {
            if (!documentIds.add(reference.documentId())) {
                throw failure(reference.documentId() == main.documentId()
                        ? ConflictErrorCode.SELF_REFERENCE : ConflictErrorCode.DUPLICATE_REFERENCE, 400);
            }
        }
    }

    private static boolean valid(SourceRequest source) {
        return source != null && source.documentId() > 0 && source.versionId() > 0
                && source.applicabilityRevision() >= 0;
    }

    private static ConflictAccessFailure mapMetadataFailure(MetadataException error) {
        return switch (error.reason()) {
            case FORBIDDEN -> failure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 403);
            case NO_PUBLISHED_VERSION -> failure(ConflictErrorCode.NO_PUBLISHED_VERSION, 409);
            case SOURCE_CHANGED -> failure(ConflictErrorCode.SOURCE_CHANGED, 409);
            case UNAVAILABLE -> failure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
            default -> failure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404);
        };
    }

    private static ConflictAccessFailure failure(ConflictErrorCode code, int status) {
        return new ConflictAccessFailure(code, status);
    }

    public record CurrentIdentity(
            long userId,
            long authEpoch
    ) {
    }

    public record SourceRequest(
            long documentId,
            long versionId,
            long applicabilityRevision
    ) {
    }

    public record AuthorizedSource(
            long actorId,
            ConflictSourceRole role,
            int ordinal,
            long documentId,
            long versionId,
            long currentSpaceId,
            long applicabilityRevision,
            UntilKind untilKind,
            LocalDate effectiveFrom,
            LocalDate effectiveUntil
    ) {
    }
}
