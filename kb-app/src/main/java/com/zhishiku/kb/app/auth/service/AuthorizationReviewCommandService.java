package com.zhishiku.kb.app.auth.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.zhishiku.kb.app.auth.mapper.AuthorizationReviewCommandMapper;
import com.zhishiku.kb.app.auth.mapper.IdentityDepartmentMapper;
import com.zhishiku.kb.app.auth.mapper.RolePermissionMapper;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewCommandRequest;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewCommandResult;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewGrant;
import com.zhishiku.kb.app.auth.model.IdentityAuditRecord;
import com.zhishiku.kb.app.auth.model.ManagementChange;
import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.config.AuthorizationReviewProperties;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.app.space.service.SpaceAuthorizer;
import com.zhishiku.kb.common.security.IdentityErrorCode;
import com.zhishiku.kb.common.security.IdentityException;
import com.zhishiku.kb.common.security.PrincipalType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 版本绑定的复核命令；源授权、不可变复核事件与固定审计回执在一个事务中提交。
 */
@Service
public class AuthorizationReviewCommandService {
    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final Set<String> AUTHORIZATION_TYPES = Set.of("SPACE_ACL", "DOCUMENT_ACL", "USER_ROLE");
    private static final String ACTION_CONFIRM = "CONFIRMED";
    private static final String ACTION_REVOKE = "REVOKED";
    private static final String ACTION_CYCLE_CHANGE = "REVIEW_CYCLE_CHANGED";
    private static final AuditScope AUDIT_SCOPE = AuditScope.AUTHORIZATION_REVIEW_DECISION;

    private final AuthorizationReviewCommandMapper mapper;
    private final IdentityDepartmentMapper identities;
    private final RolePermissionMapper roles;
    private final ManagementInvariant management;
    private final AdminQueryAccess access;
    private final SpaceAuthorizer spaceAuthorizer;
    private final AuthorizationReviewProperties reviewProperties;
    private final IdentityAuditService audit;

    public AuthorizationReviewCommandService(AuthorizationReviewCommandMapper mapper,
                                             IdentityDepartmentMapper identities,
                                             RolePermissionMapper roles,
                                             ManagementInvariant management,
                                             AdminQueryAccess access,
                                             SpaceAuthorizer spaceAuthorizer,
                                             AuthorizationReviewProperties reviewProperties,
                                             IdentityAuditService audit) {
        this.mapper = mapper;
        this.identities = identities;
        this.roles = roles;
        this.management = management;
        this.access = access;
        this.spaceAuthorizer = spaceAuthorizer;
        this.reviewProperties = reviewProperties;
        this.audit = audit;
    }

    @Transactional
    public AuthorizationReviewCommandResult confirm(String authorizationType, long grantId,
                                                    AuthorizationReviewCommandRequest request,
                                                    String requestId) {
        return execute(authorizationType, grantId, request, requestId, ACTION_CONFIRM);
    }

    @Transactional
    public AuthorizationReviewCommandResult changeReviewCycle(String authorizationType, long grantId,
                                                               AuthorizationReviewCommandRequest request,
                                                               String requestId) {
        return execute(authorizationType, grantId, request, requestId, ACTION_CYCLE_CHANGE);
    }

    @Transactional
    public AuthorizationReviewCommandResult revoke(String authorizationType, long grantId,
                                                   AuthorizationReviewCommandRequest request,
                                                   String requestId) {
        return execute(authorizationType, grantId, request, requestId, ACTION_REVOKE);
    }

    private AuthorizationReviewCommandResult execute(String authorizationType, long grantId,
                                                     AuthorizationReviewCommandRequest request,
                                                     String requestId, String action) {
        var actor = access.require(Permission.AUTHORIZATION_REVIEW_ACT);
        validateShape(authorizationType, grantId, request, action);
        String normalizedRequestId = IdentityWriteSupport.reviewRequestId(requestId);
        Integer cycleDays = selectedReviewCycle(request, action);

        mapper.lockRequest(AUDIT_SCOPE.name() + ":" + normalizedRequestId);
        IdentityAuditRecord previous = audit.existing(AUDIT_SCOPE, normalizedRequestId);
        if (previous != null) {
            return replay(previous, actor.userId(), authorizationType, grantId,
                    request.expectedRevision(), cycleDays, action);
        }

        AuthorizationReviewGrant grant = lockGrant(authorizationType, grantId, action, actor.functionalPermissions());
        authorizeCurrentGrant(grant, action, actor.functionalPermissions());
        if (grant.revision() != request.expectedRevision()) {
            throw versionConflict();
        }
        if (!ACTION_REVOKE.equals(action) && !grant.active()) {
            throw IdentityException.conflict(IdentityErrorCode.INVALID_VERSION,
                    "授权已到期，不能通过复核恢复；请重新发起授权");
        }

        String beforeState = state(grant);
        AuthorizationReviewCommandResult result;
        if (ACTION_REVOKE.equals(action)) {
            result = revokeGrant(grant, request.expectedRevision(), actor.userId(), normalizedRequestId,
                    cycleDays, beforeState);
        } else {
            result = updateReview(grant, request.expectedRevision(), cycleDays, actor.userId(),
                    normalizedRequestId, action, beforeState, actor.functionalPermissions());
        }
        return result;
    }

    private AuthorizationReviewCommandResult replay(IdentityAuditRecord previous, long actorUserId,
                                                    String authorizationType, long grantId,
                                                    long expectedRevision, Integer cycleDays, String action) {
        AuthorizationReviewCommandResult saved = readSavedResult(previous.getAfterState());
        boolean matches = Objects.equals(previous.getActorUserId(), actorUserId)
                && Objects.equals(previous.getTargetType(), AUDIT_SCOPE.targetType())
                && Objects.equals(previous.getTargetId(), grantId)
                && Objects.equals(previous.getOperation(), auditOperation(action))
                && saved != null
                && Objects.equals(saved.authorizationType(), authorizationType)
                && saved.grantId() == grantId
                && saved.expectedRevision() == expectedRevision
                && Objects.equals(saved.reviewCycleDays(), cycleDays)
                && Objects.equals(saved.action(), action);
        if (!matches) {
            throw requestConflict();
        }
        authorizeReplay(saved, action);
        return copyAsReplay(saved);
    }

    private AuthorizationReviewGrant lockGrant(String authorizationType, long grantId,
                                               String action, Set<String> actorPermissions) {
        int upcomingWindowDays = reviewProperties.upcomingWindowDays();
        return switch (authorizationType) {
            case "SPACE_ACL" -> {
                AuthorizationReviewGrant grant = mapper.lockSpaceGrant(grantId, upcomingWindowDays);
                if (grant == null) {
                    throw missingGrant();
                }
                yield grant;
            }
            case "DOCUMENT_ACL" -> {
                AuthorizationReviewGrant grant = mapper.lockDocumentGrant(grantId, upcomingWindowDays);
                if (grant == null) {
                    throw missingGrant();
                }
                yield grant;
            }
            case "USER_ROLE" -> lockUserRoleGrant(grantId, action, actorPermissions, upcomingWindowDays);
            default -> throw QueryException.invalid();
        };
    }

    private AuthorizationReviewGrant lockUserRoleGrant(long grantId, String action,
                                                       Set<String> actorPermissions, int upcomingWindowDays) {
        requireRoleReadAndAssign(actorPermissions);
        if (ACTION_REVOKE.equals(action)) {
            management.lock();
        }
        var bindingKey = mapper.findRoleBindingKeyByGrantId(grantId);
        if (bindingKey == null) {
            throw missingGrant();
        }
        if (ACTION_REVOKE.equals(action)) {
            identities.lockLifecycleForUser(bindingKey.userId());
        }
        long roleId = bindingKey.roleId();
        if (roles.lockRole(roleId) == null) {
            throw missingGrant();
        }
        AuthorizationReviewGrant grant = mapper.lockUserRoleGrant(
                grantId, Permission.managementReviewCodes(), upcomingWindowDays);
        if (grant == null) {
            throw missingGrant();
        }
        yieldRoleIdMatches(grant, roleId);
        return grant;
    }

    private void authorizeCurrentGrant(AuthorizationReviewGrant grant, String action, Set<String> actorPermissions) {
        if ("SPACE_ACL".equals(grant.authorizationType())) {
            spaceAuthorizer.requireSpaceManager(requiredId(grant.spaceId()));
            if (ACTION_REVOKE.equals(action) && "manage".equals(grant.permission())) {
                spaceAuthorizer.requireGrantManage();
            }
            return;
        }
        if ("DOCUMENT_ACL".equals(grant.authorizationType())) {
            spaceAuthorizer.requireSpaceManager(requiredId(grant.spaceId()));
            return;
        }
        if ("USER_ROLE".equals(grant.authorizationType())) {
            requireRoleReadAndAssign(actorPermissions);
            return;
        }
        throw missingGrant();
    }

    private AuthorizationReviewCommandResult updateReview(AuthorizationReviewGrant grant, long expectedRevision,
                                                          int reviewCycleDays, long actorUserId,
                                                          String requestId, String action, String beforeState,
                                                          Set<String> actorPermissions) {
        int updated = switch (grant.authorizationType()) {
            case "SPACE_ACL" -> ACTION_CONFIRM.equals(action)
                    ? mapper.confirmSpaceGrant(grant.grantId(), expectedRevision, reviewCycleDays)
                    : mapper.changeSpaceReviewCycle(grant.grantId(), expectedRevision, reviewCycleDays);
            case "DOCUMENT_ACL" -> ACTION_CONFIRM.equals(action)
                    ? mapper.confirmDocumentGrant(grant.grantId(), expectedRevision, reviewCycleDays)
                    : mapper.changeDocumentReviewCycle(grant.grantId(), expectedRevision, reviewCycleDays);
            case "USER_ROLE" -> ACTION_CONFIRM.equals(action)
                    ? mapper.confirmUserRoleGrant(grant.grantId(), expectedRevision, reviewCycleDays)
                    : mapper.changeUserRoleReviewCycle(grant.grantId(), expectedRevision, reviewCycleDays);
            default -> 0;
        };
        if (updated != 1) {
            throw versionConflict();
        }
        AuthorizationReviewGrant after = lockGrant(grant.authorizationType(), grant.grantId(), action,
                actorPermissions);
        if (after.revision() != expectedRevision + 1) {
            throw versionConflict();
        }
        AuthorizationReviewCommandResult result = result(after, action, expectedRevision, reviewCycleDays,
                after.active() ? "ACTIVE" : "EXPIRED", after.reviewStatus(), false);
        appendDecision(grant, after, actorUserId, requestId, action, result, beforeState);
        return result;
    }

    private AuthorizationReviewCommandResult revokeGrant(AuthorizationReviewGrant grant, long expectedRevision,
                                                         long actorUserId, String requestId,
                                                         Integer cycleDays, String beforeState) {
        if ("USER_ROLE".equals(grant.authorizationType())) {
            management.requireAfter(ManagementChange.unbindRole(requiredId(grant.userId()),
                    requiredId(grant.roleId())));
        }
        int deleted = switch (grant.authorizationType()) {
            case "SPACE_ACL" -> mapper.revokeSpaceGrant(grant.grantId(), expectedRevision);
            case "DOCUMENT_ACL" -> mapper.revokeDocumentGrant(grant.grantId(), expectedRevision);
            case "USER_ROLE" -> mapper.revokeUserRoleGrant(grant.grantId(), expectedRevision);
            default -> 0;
        };
        if (deleted != 1) {
            throw versionConflict();
        }
        AuthorizationReviewCommandResult result = result(grant, ACTION_REVOKE, expectedRevision, cycleDays,
                "REVOKED", "NOT_EVALUATED", false);
        String afterState = state(result);
        appendReviewEvent(grant, actorUserId, requestId, ACTION_REVOKE, null, null);
        audit.appendSuccess(AUDIT_SCOPE, requestId, actorUserId, grant.grantId(), auditOperation(ACTION_REVOKE),
                beforeState, afterState);
        return result;
    }

    private void appendDecision(AuthorizationReviewGrant before, AuthorizationReviewGrant after,
                                long actorUserId, String requestId, String action,
                                AuthorizationReviewCommandResult result, String beforeState) {
        appendReviewEvent(before, actorUserId, requestId, action,
                after.expiresAt(), after.reviewDueAt());
        audit.appendSuccess(AUDIT_SCOPE, requestId, actorUserId, before.grantId(), auditOperation(action),
                beforeState, state(result));
    }

    private void appendReviewEvent(AuthorizationReviewGrant grant, long actorUserId, String requestId,
                                   String action, java.time.OffsetDateTime afterExpiresAt,
                                   java.time.OffsetDateTime afterReviewDueAt) {
        long eventRevision = ACTION_REVOKE.equals(action) ? grant.revision() : grant.revision() + 1;
        if (mapper.appendReviewEvent(grant.authorizationType(), grant.grantId(), eventRevision, actorUserId,
                AUDIT_SCOPE.name(), requestId, action, grant.expiresAt(), afterExpiresAt,
                grant.reviewDueAt(), afterReviewDueAt) != 1) {
            throw new IllegalStateException("授权复核事件写入失败");
        }
    }

    private void authorizeReplay(AuthorizationReviewCommandResult saved, String action) {
        if ("SPACE_ACL".equals(saved.authorizationType())) {
            if (mapper.lockSpace(requiredId(saved.spaceId())) == null) {
                throw missingGrant();
            }
            spaceAuthorizer.requireSpaceManager(requiredId(saved.spaceId()));
            if (ACTION_REVOKE.equals(action) && "manage".equals(saved.permission())) {
                spaceAuthorizer.requireGrantManage();
            }
            return;
        }
        if ("DOCUMENT_ACL".equals(saved.authorizationType())) {
            Long currentSpaceId = mapper.lockCurrentDocumentSpace(requiredId(saved.documentId()));
            if (!Objects.equals(currentSpaceId, saved.spaceId())) {
                throw missingGrant();
            }
            spaceAuthorizer.requireSpaceManager(requiredId(currentSpaceId));
            return;
        }
        if ("USER_ROLE".equals(saved.authorizationType())) {
            var actor = access.require(Permission.AUTHORIZATION_REVIEW_ACT);
            requireRoleReadAndAssign(actor.functionalPermissions());
            if (roles.lockRole(requiredId(saved.roleId())) == null
                    || !identities.hasManagementReviewScope(saved.roleId(), Permission.managementReviewCodes())) {
                throw missingGrant();
            }
            return;
        }
        throw missingGrant();
    }

    private AuthorizationReviewCommandResult result(AuthorizationReviewGrant grant, String action,
                                                    long expectedRevision, Integer cycleDays,
                                                    String authorizationStatus, String reviewStatus,
                                                    boolean replayed) {
        return new AuthorizationReviewCommandResult(grant.authorizationType(), grant.grantId(), action,
                expectedRevision, cycleDays, grant.revision(), grant.spaceId(), grant.documentId(),
                grant.userId(), grant.roleId(), principalType(grant.principalTypeCode()), grant.principalId(),
                grant.permission(), ACTION_REVOKE.equals(action) ? null : grant.expiresAt(),
                ACTION_REVOKE.equals(action) ? null : grant.reviewDueAt(),
                ACTION_REVOKE.equals(action) ? null : grant.lastReviewedAt(),
                authorizationStatus, reviewStatus, replayed);
    }

    private static AuthorizationReviewCommandResult copyAsReplay(AuthorizationReviewCommandResult result) {
        return new AuthorizationReviewCommandResult(result.authorizationType(), result.grantId(), result.action(),
                result.expectedRevision(), result.reviewCycleDays(), result.revision(), result.spaceId(),
                result.documentId(), result.userId(), result.roleId(), result.principalType(), result.principalId(),
                result.permission(), result.expiresAt(), result.reviewDueAt(), result.lastReviewedAt(),
                result.authorizationStatus(), result.reviewStatus(), true);
    }

    private static void validateShape(String authorizationType, long grantId,
                                      AuthorizationReviewCommandRequest request, String action) {
        if (!AUTHORIZATION_TYPES.contains(authorizationType)) {
            throw QueryException.invalid();
        }
        if (grantId <= 0 || request == null || request.expectedRevision() <= 0) {
            throw IdentityException.badRequest("授权标识和预期修订必须为正数");
        }
        if (ACTION_REVOKE.equals(action) && request.reviewCycleDays() != null) {
            throw IdentityException.badRequest("撤销请求不接受复核周期");
        }
    }

    private Integer selectedReviewCycle(AuthorizationReviewCommandRequest request, String action) {
        Integer selected = request.reviewCycleDays();
        if (ACTION_REVOKE.equals(action)) {
            return null;
        }
        if (selected == null && ACTION_CONFIRM.equals(action)) {
            selected = reviewProperties.defaultReviewCycleDays();
        }
        if (selected == null || !reviewProperties.reviewCycleDays().contains(selected)) {
            throw IdentityException.badRequest("复核周期只能为 90、180 或 365 天");
        }
        return selected;
    }

    private static void requireRoleReadAndAssign(Set<String> actorPermissions) {
        if (!actorPermissions.contains(Permission.IDENTITY_ROLE_READ.code())
                || !actorPermissions.contains(Permission.IDENTITY_ROLE_ASSIGN.code())) {
            throw QueryException.forbidden();
        }
    }

    private static void yieldRoleIdMatches(AuthorizationReviewGrant grant, long expectedRoleId) {
        if (!Objects.equals(grant.roleId(), expectedRoleId)) {
            throw versionConflict();
        }
    }

    private static String principalType(Short principalTypeCode) {
        if (principalTypeCode == null) {
            return null;
        }
        return Arrays.stream(PrincipalType.values())
                .filter(type -> type.code() == principalTypeCode)
                .map(Enum::name)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("ACL 主体类型不在目录中"));
    }

    private static String state(AuthorizationReviewGrant grant) {
        return writeJson(new AuditState(grant.authorizationType(), grant.grantId(), grant.revision(),
                grant.spaceId(), grant.documentId(), grant.userId(), grant.roleId(),
                principalType(grant.principalTypeCode()), grant.principalId(), grant.permission(),
                grant.expiresAt(), grant.reviewDueAt(), grant.lastReviewedAt(),
                grant.active() ? "ACTIVE" : "EXPIRED", grant.reviewStatus(), null, null, null));
    }

    private static String state(AuthorizationReviewCommandResult result) {
        return writeJson(new AuditState(result.authorizationType(), result.grantId(), result.revision(),
                result.spaceId(), result.documentId(), result.userId(), result.roleId(),
                result.principalType(), result.principalId(), result.permission(), result.expiresAt(),
                result.reviewDueAt(), result.lastReviewedAt(), result.authorizationStatus(), result.reviewStatus(),
                result.action(), result.expectedRevision(), result.reviewCycleDays()));
    }

    private static String writeJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("授权复核审计摘要无法序列化", error);
        }
    }

    private static AuthorizationReviewCommandResult readSavedResult(String json) {
        try {
            return JSON.readValue(json, AuthorizationReviewCommandResult.class);
        } catch (JsonProcessingException | IllegalArgumentException error) {
            return null;
        }
    }

    private static String auditOperation(String action) {
        return switch (action) {
            case ACTION_CONFIRM -> "review-confirm";
            case ACTION_REVOKE -> "review-revoke";
            case ACTION_CYCLE_CHANGE -> "review-cycle-change";
            default -> throw new IllegalArgumentException("未知授权复核动作");
        };
    }

    private static long requiredId(Long value) {
        if (value == null || value <= 0) {
            throw new IllegalStateException("复核授权缺少必要目标标识");
        }
        return value;
    }

    private static IdentityException missingGrant() {
        return IdentityException.notFound("授权不存在或当前不可管理");
    }

    private static IdentityException versionConflict() {
        return IdentityException.conflict(IdentityErrorCode.INVALID_VERSION,
                "授权修订已变化或授权已失效，请重新读取");
    }

    private static IdentityException requestConflict() {
        return IdentityException.conflict(IdentityErrorCode.CONFLICT,
                "请求标识已用于不同复核决定");
    }

    private record AuditState(
            String authorizationType,
            long grantId,
            long revision,
            Long spaceId,
            Long documentId,
            Long userId,
            Long roleId,
            String principalType,
            Long principalId,
            String permission,
            java.time.OffsetDateTime expiresAt,
            java.time.OffsetDateTime reviewDueAt,
            java.time.OffsetDateTime lastReviewedAt,
            String authorizationStatus,
            String reviewStatus,
            String action,
            Long expectedRevision,
            Integer reviewCycleDays
    ) {
    }
}
