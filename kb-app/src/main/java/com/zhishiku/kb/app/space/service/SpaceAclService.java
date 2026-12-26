package com.zhishiku.kb.app.space.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.auth.service.AuditScope;
import com.zhishiku.kb.app.auth.service.IdentityAuditService;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.config.AuthorizationReviewProperties;
import com.zhishiku.kb.app.space.mapper.SpaceMapper;
import com.zhishiku.kb.app.space.model.SpaceAclBatchGrantResult;
import com.zhishiku.kb.app.space.model.SpaceAclBatchRevokeItem;
import com.zhishiku.kb.app.space.model.SpaceAclBatchRevokeResult;
import com.zhishiku.kb.app.space.model.SpaceAclDeadlineResult;
import com.zhishiku.kb.app.space.model.SpaceAclPrincipal;
import com.zhishiku.kb.app.space.model.SpaceAclRecord;
import com.zhishiku.kb.common.security.IdentityErrorCode;
import com.zhishiku.kb.common.security.IdentityException;
import com.zhishiku.kb.common.security.PermissionScope;
import com.zhishiku.kb.common.security.PrincipalType;
import com.zhishiku.kb.common.security.SpaceAclGrantResult;
import com.zhishiku.kb.common.security.SpaceAclSummary;
import com.zhishiku.kb.common.review.ReviewCommandBinding;
import com.zhishiku.kb.app.space.web.dto.SpaceAclDeadlineRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/**
 * 空间授权名单的授予、撤销与列出。
 *
 * <h2>可授予的权限位白名单</h2>
 * 允许 {@code view} / {@code download} / {@code edit} / {@code review} / {@code comment}。
 * review 仅参与空间审核人池判定，comment 仅为发表评论资格；两者都不授予正文、下载或足够密级。
 *
 * <p>{@code manage} 不在白名单里单独走一条路：它只允许持有 space:grant-manage 的操作者授出，
 * 因为 manage 的分量等同于该空间上的全部权限（持有者可以把 edit 授给自己
 * 所在的部门），允许空间管理员授出它等于允许管理资格自我扩散。
 */
@Service
public class SpaceAclService {

    private static final Logger log = LoggerFactory.getLogger(SpaceAclService.class);
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    /**
     * 可经本接口授予的权限位。manage 单独判定，不在此列。
     */
    private static final Set<String> GRANTABLE =
            Set.of(PermissionService.PERM_VIEW, PermissionService.PERM_DOWNLOAD, PermissionService.PERM_EDIT,
                    PermissionService.PERM_REVIEW, PermissionService.PERM_COMMENT);

    private final SpaceMapper mapper;
    private final SpaceAuthorizer authorizer;
    private final IdentityAuditService audit;
    private final AuthorizationReviewProperties reviewProperties;

    public SpaceAclService(SpaceMapper mapper, SpaceAuthorizer authorizer) {
        this(mapper, authorizer, null, new AuthorizationReviewProperties(365, 365, 30));
    }

    public SpaceAclService(SpaceMapper mapper, SpaceAuthorizer authorizer, IdentityAuditService audit) {
        this(mapper, authorizer, audit, new AuthorizationReviewProperties(365, 365, 30));
    }

    @Autowired
    public SpaceAclService(SpaceMapper mapper, SpaceAuthorizer authorizer, IdentityAuditService audit,
                           AuthorizationReviewProperties reviewProperties) {
        this.mapper = mapper;
        this.authorizer = authorizer;
        this.audit = audit;
        this.reviewProperties = reviewProperties;
    }

    @Transactional
    public SpaceAclGrantResult grant(long spaceId, PrincipalType principalType, long principalId,
                                     String permission, Long actorUserId, String requestId) {
        return grant(spaceId, principalType, principalId, permission, null, null, actorUserId, requestId);
    }

    @Transactional
    public SpaceAclGrantResult grant(long spaceId, PrincipalType principalType, long principalId,
                                     String permission, OffsetDateTime requestedExpiry, Integer requestedReviewCycle,
                                     Long actorUserId, String requestId) {
        String normalizedPermission = normalizePermission(permission);
        boolean manage = PermissionService.PERM_MANAGE.equals(normalizedPermission);
        long actor = manage
                ? authorizer.requireGrantManage()
                : authorizer.requireSpaceManager(spaceId);
        Long effectiveActor = actorUserId == null ? actor : actorUserId;
        String request = normalizeBatchRequestId(requestId);
        GrantOptions options = grantOptions(requestedExpiry, requestedReviewCycle);
        String intent = grantIntent(spaceId, principalType, principalId, normalizedPermission, options,
                requestedReviewCycle);
        mapper.lockBatchRequest(AuditScope.SPACE_ACL_GRANT.name() + ":" + request);
        var previous = audit.existing(AuditScope.SPACE_ACL_GRANT, request);
        if (previous != null) {
            if (!Objects.equals(previous.getActorUserId(), effectiveActor) || !Objects.equals(previous.getTargetId(), spaceId)
                    || !Objects.equals(previous.getBeforeState(), intent)) {
                throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
            }
            try {
                GrantAuditSnapshot saved = JSON.readValue(previous.getAfterState(), GrantAuditSnapshot.class);
                if (saved == null || !Objects.equals(saved.intent(), intent) || saved.acl() == null) {
                    throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
                }
                return new SpaceAclGrantResult(saved.acl(), saved.alreadyGranted(), saved.clearanceBlockedPrincipalCount());
            } catch (JsonProcessingException | IllegalArgumentException invalid) {
                throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
            }
        }

        if (principalType == PrincipalType.ROLE) {
            authorizer.requireRoleReference(principalId);
        }
        Instant databaseNow = requireDatabaseTime();
        validateExpiry(options.expiresAt(), databaseNow);
        boolean changed = mapper.grantAclVersioned(spaceId, principalType.code(), principalId,
                normalizedPermission, timestamp(options.expiresAt()), options.reviewCycleDays()) == 1;
        SpaceAclRecord record = mapper.findAcl(spaceId, principalType.code(), principalId,
                normalizedPermission, reviewProperties.upcomingWindowDays());
        if (record == null) {
            if (options.expiresAt() != null) {
                validateExpiry(options.expiresAt(), requireDatabaseTime());
            }
            throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "授权状态已变化，请重新读取");
        }
        if (!Boolean.TRUE.equals(record.getActive())) {
            if (options.expiresAt() != null) {
                validateExpiry(options.expiresAt(), requireDatabaseTime());
            }
            throw IdentityException.conflict(IdentityErrorCode.INVALID_VERSION,
                    "授权已到期，请使用新的未来到期时间重新授予");
        }
        if (options.expiresAt() != null) {
            validateExpiry(options.expiresAt(), requireDatabaseTime());
        }
        SpaceAclSummary summary = summary(record);
        long blocked = changed ? countClearanceBlocked(spaceId, principalType, principalId) : 0;
        if (changed) {
            appendGrantEvent(record, effectiveActor, AuditScope.SPACE_ACL_GRANT, request);
        }
        GrantAuditSnapshot snapshot = new GrantAuditSnapshot(intent, summary, !changed, blocked);
        try {
            audit.appendSuccess(AuditScope.SPACE_ACL_GRANT, request, effectiveActor, spaceId,
                    "grant", intent, JSON.writeValueAsString(snapshot));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("授权审计快照无法序列化", e);
        }
        if (blocked > 0) {
            log.info("授权已写入但部分主体受密级限制: spaceId={} principal={} blocked={}",
                    spaceId, record.getPrincipalKey(), blocked);
        }
        return new SpaceAclGrantResult(summary, !changed, blocked);
    }

    @Transactional
    public SpaceAclBatchGrantResult grantBatch(long spaceId, List<SpaceAclPrincipal> principals,
                                               List<String> permissions, String requestId) {
        return grantBatch(spaceId, principals, permissions, null, null, requestId);
    }

    @Transactional
    public SpaceAclBatchGrantResult grantBatch(long spaceId, List<SpaceAclPrincipal> principals,
                                               List<String> permissions, OffsetDateTime requestedExpiry,
                                               Integer requestedReviewCycle, String requestId) {
        List<String> normalized = validateBatch(principals, permissions);
        if (spaceId <= 0) {
            throw IdentityException.badRequest("spaceId 必须为正整数");
        }
        String request = normalizeBatchRequestId(requestId);
        GrantOptions options = grantOptions(requestedExpiry, requestedReviewCycle);
        long actor = normalized.contains(PermissionService.PERM_MANAGE)
                ? authorizer.requireGrantManage() : authorizer.requireSpaceManager(spaceId);
        mapper.lockBatchRequest(AuditScope.SPACE_ACL_BATCH_GRANT.name() + ":" + request);
        String intent = batchGrantIntent(spaceId, principals, normalized, options, requestedReviewCycle);
        var previous = audit.existing(AuditScope.SPACE_ACL_BATCH_GRANT, request);
        if (previous != null) {
            if (!Objects.equals(previous.getActorUserId(), actor)
                    || !Objects.equals(previous.getTargetId(), spaceId)
                    || !Objects.equals(previous.getBeforeState(), intent)) {
                throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
            }
            try {
                var saved = JSON.readValue(previous.getAfterState(), SpaceAclBatchGrantResult.class);
                if (saved == null || saved.spaceId() != spaceId
                        || !matchesGrantContent(saved, principals, normalized, options, requestedReviewCycle)) {
                    throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
                }
                return new SpaceAclBatchGrantResult(saved.spaceId(), saved.items(), saved.grantedCount(),
                        saved.alreadyGrantedCount(), saved.clearanceBlockedPrincipalCount(), saved.expiresAt(),
                        saved.reviewCycleDays(), true);
            } catch (JsonProcessingException | IllegalArgumentException e) {
                throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
            }
        }
        validateExpiry(options.expiresAt(), requireDatabaseTime());
        // 整批角色引用先校验完毕，避免后续无效主体导致先前条目提前写入。
        for (SpaceAclPrincipal principal : principals) {
            if (principal.principalType() == PrincipalType.ROLE) {
                authorizer.requireRoleReference(principal.principalId());
            }
        }
        List<SpaceAclBatchGrantResult.Item> items = new ArrayList<>();
        long granted = 0;
        long blocked = 0;
        for (SpaceAclPrincipal principal : principals) {
            boolean newlyGranted = false;
            for (String permission : normalized) {
                boolean changed = mapper.grantAclVersioned(spaceId, principal.principalType().code(),
                        principal.principalId(), permission, timestamp(options.expiresAt()), options.reviewCycleDays()) == 1;
                SpaceAclRecord acl = mapper.findAcl(spaceId, principal.principalType().code(), principal.principalId(),
                        permission, reviewProperties.upcomingWindowDays());
                if (acl == null) {
                    if (options.expiresAt() != null) {
                        validateExpiry(options.expiresAt(), requireDatabaseTime());
                    }
                    throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "授权状态已变化，请重新读取");
                }
                if (!Boolean.TRUE.equals(acl.getActive())) {
                    if (options.expiresAt() != null) {
                        validateExpiry(options.expiresAt(), requireDatabaseTime());
                    }
                    throw IdentityException.conflict(IdentityErrorCode.INVALID_VERSION,
                            "授权已到期，请使用新的未来到期时间重新授予");
                }
                if (changed) {
                    granted++;
                    newlyGranted = true;
                    appendGrantEvent(acl, actor, AuditScope.SPACE_ACL_BATCH_GRANT, request);
                }
                items.add(new SpaceAclBatchGrantResult.Item(principal.principalType(), principal.principalId(),
                        permission, !changed, acl.getRevision(), acl.getExpiresAt(), acl.getReviewDueAt()));
            }
            if (newlyGranted) {
                blocked += countClearanceBlocked(spaceId, principal.principalType(), principal.principalId());
            }
        }
        if (options.expiresAt() != null) {
            validateExpiry(options.expiresAt(), requireDatabaseTime());
        }
        var result = new SpaceAclBatchGrantResult(spaceId, List.copyOf(items), granted, items.size() - granted,
                blocked, options.expiresAt() == null ? null : OffsetDateTime.ofInstant(options.expiresAt(), ZoneOffset.UTC),
                options.reviewCycleDays(), false);
        try {
            String after = JSON.writeValueAsString(result);
            audit.appendSuccess(AuditScope.SPACE_ACL_BATCH_GRANT, request, actor, spaceId, "batch-grant", intent, after);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("批量授权审计快照无法序列化", e);
        }
        return result;
    }

    @Transactional
    public SpaceAclDeadlineResult changeDeadline(long spaceId, SpaceAclDeadlineRequest request,
                                                  String headerRequestId) {
        String normalizedPermission = normalizePermission(request.permission());
        boolean manage = PermissionService.PERM_MANAGE.equals(normalizedPermission);
        long actor = manage ? authorizer.requireGrantManage() : authorizer.requireSpaceManager(spaceId);
        String requestId = normalizeBatchRequestId(request.requestId() == null || request.requestId().isBlank()
                ? headerRequestId : request.requestId());
        Instant requestedExpiry = expiryInstant(request.expiresAt());
        String intent = deadlineIntent(spaceId, request, normalizedPermission, requestedExpiry);
        AuditScope scope = AuditScope.SPACE_ACL_DEADLINE_CHANGE;

        mapper.lockBatchRequest(scope.name() + ":" + requestId);
        var previous = audit.existing(scope, requestId);
        if (previous != null) {
            if (!Objects.equals(previous.getActorUserId(), actor) || !Objects.equals(previous.getTargetId(), spaceId)) {
                throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
            }
            try {
                DeadlineAuditSnapshot saved = JSON.readValue(previous.getAfterState(), DeadlineAuditSnapshot.class);
                if (saved == null || !Objects.equals(saved.intent(), intent) || saved.result() == null) {
                    throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
                }
                return new SpaceAclDeadlineResult(saved.result().acl(), saved.result().changed(), true);
            } catch (JsonProcessingException | IllegalArgumentException invalid) {
                throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
            }
        }

        Instant databaseNow = requireDatabaseTime();
        validateExpiry(requestedExpiry, databaseNow);
        SpaceAclRecord before = mapper.findAcl(spaceId, request.principalType().code(), request.principalId(),
                normalizedPermission, reviewProperties.upcomingWindowDays());
        if (before == null) {
            throw IdentityException.notFound("空间授权不存在");
        }
        if (Boolean.FALSE.equals(before.getActive())) {
            throw IdentityException.conflict(IdentityErrorCode.INVALID_VERSION,
                    "授权已过期，请通过新的授权请求重新授予");
        }
        if (!Objects.equals(before.getRevision(), request.expectedRevision())) {
            throw IdentityException.conflict(IdentityErrorCode.INVALID_VERSION, "授权修订已变化，请重新读取后再修改期限");
        }
        String beforeState = state(summary(before));
        int updated = mapper.changeAclDeadline(spaceId, request.principalType().code(), request.principalId(),
                normalizedPermission, request.expectedRevision(), timestamp(requestedExpiry));
        if (updated != 1) {
            if (requestedExpiry != null) {
                validateExpiry(requestedExpiry, requireDatabaseTime());
            }
            throw IdentityException.conflict(IdentityErrorCode.INVALID_VERSION, "授权修订已变化或授权已过期，请重新读取");
        }
        SpaceAclRecord after = mapper.findAcl(spaceId, request.principalType().code(), request.principalId(),
                normalizedPermission, reviewProperties.upcomingWindowDays());
        if (after == null) {
            throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "授权状态已变化，请重新读取");
        }
        var result = new SpaceAclDeadlineResult(summary(after), true, false);
        try {
            appendReviewEvent(after.getId(), after.getRevision(), actor, scope, requestId, "EXPIRY_CHANGED",
                    before.getExpiresAt(), after.getExpiresAt(), before.getReviewDueAt(), after.getReviewDueAt());
            audit.appendSuccess(scope, requestId, actor, spaceId, "deadline-change", beforeState,
                    JSON.writeValueAsString(new DeadlineAuditSnapshot(intent, result)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("授权期限审计快照无法序列化", e);
        }
        return result;
    }

    private static boolean matchesGrantContent(SpaceAclBatchGrantResult saved,
                                               List<SpaceAclPrincipal> principals, List<String> permissions,
                                               GrantOptions options, Integer requestedReviewCycle) {
        if (saved.items() == null) {
            return false;
        }
        Set<SpaceAclPrincipal> savedPrincipals = new HashSet<>();
        Set<String> savedPermissions = new HashSet<>();
        for (var item : saved.items()) {
            if (item == null || item.principalType() == null || item.permission() == null) {
                return false;
            }
            savedPrincipals.add(new SpaceAclPrincipal(item.principalType(), item.principalId()));
            savedPermissions.add(item.permission());
        }
        return savedPrincipals.equals(new HashSet<>(principals))
                && savedPermissions.equals(new HashSet<>(permissions))
                && (requestedReviewCycle == null
                    ? reviewCycleAllowed(saved.reviewCycleDays())
                    : saved.reviewCycleDays() == requestedReviewCycle)
                && Objects.equals(saved.expiresAt() == null ? null : saved.expiresAt().toInstant(), options.expiresAt());
    }

    private static boolean reviewCycleAllowed(int value) {
        return value == 90 || value == 180 || value == 365;
    }

    /** 纯输入规则，供正式写入和只读预演共用，不读取回执或持锁。 */
    public static List<String> validateBatch(List<SpaceAclPrincipal> principals, List<String> permissions) {
        if (principals == null || principals.isEmpty() || principals.size() > 50) {
            throw IdentityException.badRequest("主体列表不能为空，须包含 1 至 50 个主体，上限为 50");
        }
        if (permissions == null || permissions.isEmpty() || permissions.size() > 6) {
            throw IdentityException.badRequest("权限位列表不能为空，须包含 1 至 6 个权限位，上限为 6");
        }
        Set<SpaceAclPrincipal> uniquePrincipals = new HashSet<>();
        for (SpaceAclPrincipal principal : principals) {
            if (principal == null || principal.principalType() == null || principal.principalId() <= 0) {
                throw IdentityException.badRequest("主体类型必须为 USER、ROLE、DEPT，主体 ID 必须为正整数；主体上限为 50");
            }
            if (!uniquePrincipals.add(principal)) {
                throw IdentityException.badRequest("主体重复：" + principal.principalType() + ":"
                        + principal.principalId() + "；主体上限为 50");
            }
        }
        List<String> normalized = new ArrayList<>();
        for (String permission : permissions) {
            String value;
            try {
                value = normalizePermission(permission);
            } catch (IdentityException error) {
                throw IdentityException.badRequest(error.getMessage() + "；权限位上限为 6");
            }
            if (normalized.contains(value)) {
                throw IdentityException.badRequest("权限位重复：" + value + "；权限位上限为 6");
            }
            normalized.add(value);
        }
        return normalized;
    }

    @Transactional
    public SpaceAclBatchRevokeResult revokeBatch(long spaceId, List<SpaceAclBatchRevokeItem> items, String requestId) {
        List<SpaceAclBatchRevokeItem> normalized = validateRevokeBatch(items);
        if (spaceId <= 0) {
            throw IdentityException.badRequest("spaceId 必须为正整数");
        }
        String request = normalizeBatchRequestId(requestId);
        long actor = normalized.stream().anyMatch(item -> PermissionService.PERM_MANAGE.equals(item.permission()))
                ? authorizer.requireGrantManage() : authorizer.requireSpaceManager(spaceId);
        mapper.lockBatchRequest(AuditScope.SPACE_ACL_BATCH_REVOKE.name() + ":" + request);
        var previous = audit.existing(AuditScope.SPACE_ACL_BATCH_REVOKE, request);
        if (previous != null) {
            if (!Objects.equals(previous.getActorUserId(), actor) || !Objects.equals(previous.getTargetId(), spaceId)) {
                throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
            }
            try {
                BatchRevokeAudit snapshot = JSON.readValue(previous.getAfterState(), BatchRevokeAudit.class);
                if (snapshot == null || snapshot.items() == null || snapshot.spaceId() != spaceId) {
                    throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
                }
                var saved = new SpaceAclBatchRevokeResult(snapshot.spaceId(), snapshot.items(),
                        snapshot.removedCount(), snapshot.absentCount(), false);
                if (!matchesRevokeContent(saved, normalized)) {
                    throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
                }
                return new SpaceAclBatchRevokeResult(saved.spaceId(), saved.items(), saved.removedCount(),
                        saved.absentCount(), true);
            } catch (JsonProcessingException | IllegalArgumentException e) {
                throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
            }
        }
        List<SpaceAclBatchRevokeResult.Item> results = new ArrayList<>();
        Map<SpaceAclBatchRevokeItem, SpaceAclRecord> lockedGrants = new java.util.LinkedHashMap<>();
        Set<SpaceAclBatchRevokeItem> removedItems = new HashSet<>();
        List<SpaceAclBatchRevokeItem> lockOrder = normalized.stream()
                .sorted(java.util.Comparator.comparingInt((SpaceAclBatchRevokeItem item) -> item.principalType().code())
                        .thenComparingLong(SpaceAclBatchRevokeItem::principalId)
                        .thenComparing(SpaceAclBatchRevokeItem::permission))
                .toList();
        for (var item : lockOrder) {
            SpaceAclRecord before = mapper.lockAcl(spaceId, item.principalType().code(), item.principalId(),
                    item.permission(), reviewProperties.upcomingWindowDays());
            if (before != null) {
                lockedGrants.put(item, before);
            }
        }
        long removedCount = 0;
        for (var item : lockOrder) {
            SpaceAclRecord before = lockedGrants.get(item);
            boolean removed = before != null && mapper.revokeAcl(spaceId, item.principalType().code(),
                    item.principalId(), item.permission()) > 0;
            if (removed) {
                removedCount++;
                removedItems.add(item);
                appendReviewEvent(before.getId(), before.getRevision(), actor, AuditScope.SPACE_ACL_BATCH_REVOKE,
                        request, "REVOKED", before.getExpiresAt(), null, before.getReviewDueAt(), null);
            }
        }
        for (var item : normalized) {
            results.add(new SpaceAclBatchRevokeResult.Item(item.principalType(), item.principalId(),
                    item.permission(), removedItems.contains(item)));
        }
        var result = new SpaceAclBatchRevokeResult(spaceId, List.copyOf(results), removedCount,
                results.size() - removedCount, false);
        try {
            List<ReviewGrantAudit> reviewGrants = removedItems.stream().map(lockedGrants::get)
                    .map(SpaceAclService::reviewGrantAudit).toList();
            String after = JSON.writeValueAsString(new BatchRevokeAudit(spaceId, result.items(),
                    result.removedCount(), result.absentCount(), reviewGrants));
            audit.appendSuccess(AuditScope.SPACE_ACL_BATCH_REVOKE, request, actor, spaceId, "batch-revoke", "{}", after);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("批量撤销审计快照无法序列化", e);
        }
        return result;
    }

    private static String normalizeBatchRequestId(String requestId) {
        // 与审计键使用相同的 trim 规则，锁和审计必须绑定到同一个标识。
        String normalized = requestId == null ? "" : requestId.trim();
        if (normalized.isBlank()) {
            throw IdentityException.badRequest("缺少请求标识 X-Request-Id");
        }
        return normalized;
    }

    private GrantOptions grantOptions(OffsetDateTime requestedExpiry, Integer requestedReviewCycle) {
        int cycle = requestedReviewCycle == null ? reviewProperties.defaultReviewCycleDays() : requestedReviewCycle;
        if (!reviewProperties.reviewCycleDays().contains(cycle)) {
            throw IdentityException.badRequest("授权复核周期只能为 90、180 或 365 天");
        }
        return new GrantOptions(expiryInstant(requestedExpiry), cycle);
    }

    private static Instant expiryInstant(OffsetDateTime value) {
        return value == null ? null : value.toInstant().truncatedTo(ChronoUnit.MICROS);
    }

    private static Instant expiryInstant(Instant value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.MICROS);
    }

    private Instant requireDatabaseTime() {
        Instant now = mapper.databaseTime();
        if (now == null) {
            throw new IllegalStateException("授权数据库时间不可用");
        }
        return now;
    }

    private void validateExpiry(Instant expiresAt, Instant databaseNow) {
        if (expiresAt == null) {
            return;
        }
        if (!expiresAt.isAfter(databaseNow)) {
            throw IdentityException.badRequest("授权到期时刻必须晚于当前数据库时间");
        }
        Instant maximum = databaseNow.plus(reviewProperties.maximumGrantDays(), java.time.temporal.ChronoUnit.DAYS);
        if (expiresAt.isAfter(maximum)) {
            throw IdentityException.badRequest("授权期限超过服务端最大限时授权期限");
        }
    }

    private static OffsetDateTime timestamp(Instant value) {
        return value == null ? null : OffsetDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private void appendGrantEvent(SpaceAclRecord record, long actor, AuditScope scope, String requestId) {
        appendReviewEvent(record.getId(), record.getRevision(), actor, scope, requestId, "GRANTED", null,
                record.getExpiresAt(), null, record.getReviewDueAt());
    }

    private void appendReviewEvent(Long grantId, Long revision, long actor, AuditScope scope, String requestId,
                                   String action, OffsetDateTime beforeExpiry, OffsetDateTime afterExpiry,
                                   OffsetDateTime beforeReviewDueAt, OffsetDateTime afterReviewDueAt) {
        String normalizedRequestId;
        try {
            normalizedRequestId = ReviewCommandBinding.requireRequestId(requestId == null ? null : requestId.trim());
        } catch (IllegalArgumentException invalid) {
            throw IdentityException.badRequest("请求标识无效");
        }
        if (grantId == null || revision == null || mapper.appendAuthorizationReviewEvent(grantId, revision, actor,
                scope.name(), normalizedRequestId, action, beforeExpiry, afterExpiry, beforeReviewDueAt,
                afterReviewDueAt) != 1) {
            throw new IllegalStateException("授权复核事件写入失败");
        }
    }

    private static ReviewGrantAudit reviewGrantAudit(SpaceAclRecord record) {
        return new ReviewGrantAudit(record.getId(), record.getRevision(), record.principalTypeEnum().name(),
                record.getPrincipalId(), record.getPermission(), record.getExpiresAt(), record.getReviewDueAt(),
                record.getLastReviewedAt());
    }

    private static String grantIntent(long spaceId, PrincipalType principalType, long principalId,
                                      String permission, GrantOptions options, Integer requestedReviewCycle) {
        return json(new GrantIntent(spaceId, principalType.name(), principalId, permission,
                options.expiresAt() == null ? null : options.expiresAt().toString(), requestedReviewCycle));
    }

    private static String batchGrantIntent(long spaceId, List<SpaceAclPrincipal> principals,
                                           List<String> permissions, GrantOptions options,
                                           Integer requestedReviewCycle) {
        List<String> principalKeys = principals.stream().map(principal -> principal.principalType().name()
                        + ":" + principal.principalId()).sorted().toList();
        List<String> sortedPermissions = permissions.stream().sorted().toList();
        return json(new BatchGrantIntent(spaceId, principalKeys, sortedPermissions,
                options.expiresAt() == null ? null : options.expiresAt().toString(), requestedReviewCycle));
    }

    private static String deadlineIntent(long spaceId, SpaceAclDeadlineRequest request, String permission,
                                         Instant expiresAt) {
        return json(new DeadlineIntent(spaceId, request.principalType().name(), request.principalId(), permission,
                request.expectedRevision(), expiresAt == null ? null : expiresAt.toString()));
    }

    private static String json(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("授权请求意图无法序列化", e);
        }
    }

    private record GrantOptions(Instant expiresAt, int reviewCycleDays) {
    }

    private record GrantIntent(long spaceId, String principalType, long principalId, String permission,
                               String expiresAt, Integer requestedReviewCycleDays) {
    }

    private record BatchGrantIntent(long spaceId, List<String> principalKeys, List<String> permissions,
                                    String expiresAt, Integer requestedReviewCycleDays) {
    }

    private record DeadlineIntent(long spaceId, String principalType, long principalId, String permission,
                                  long expectedRevision, String expiresAt) {
    }

    private record GrantAuditSnapshot(String intent, SpaceAclSummary acl, boolean alreadyGranted,
                                      long clearanceBlockedPrincipalCount) {
    }

    private record DeadlineAuditSnapshot(String intent, SpaceAclDeadlineResult result) {
    }

    private record BatchRevokeAudit(
            long spaceId,
            List<SpaceAclBatchRevokeResult.Item> items,
            long removedCount,
            long absentCount,
            List<ReviewGrantAudit> reviewGrants
    ) {
    }

    private record ReviewGrantAudit(
            long grantId,
            long revision,
            String principalType,
            long principalId,
            String permission,
            OffsetDateTime expiresAt,
            OffsetDateTime reviewDueAt,
            OffsetDateTime lastReviewedAt
    ) {
    }

    private record SingleRevokeAudit(
            long spaceId,
            String principalKey,
            String permission,
            List<ReviewGrantAudit> reviewGrants
    ) {
    }

    /** 显式撤销条目的纯校验，不要求残留主体仍然存在。 */
    public static List<SpaceAclBatchRevokeItem> validateRevokeBatch(List<SpaceAclBatchRevokeItem> items) {
        if (items == null || items.isEmpty() || items.size() > 300) {
            throw IdentityException.badRequest("撤销条目不能为空，须包含 1 至 300 条，上限为 300");
        }
        List<SpaceAclBatchRevokeItem> normalized = new ArrayList<>();
        Set<SpaceAclBatchRevokeItem> seen = new HashSet<>();
        for (var item : items) {
            if (item == null || item.principalType() == null || item.principalId() <= 0) {
                throw IdentityException.badRequest("主体类型必须为 USER、ROLE、DEPT，主体 ID 必须为正整数；条目上限为 300");
            }
            String permission;
            try {
                permission = normalizePermission(item.permission());
            } catch (IdentityException error) {
                throw IdentityException.badRequest(error.getMessage() + "；条目上限为 300");
            }
            var value = new SpaceAclBatchRevokeItem(item.principalType(), item.principalId(), permission);
            if (!seen.add(value)) {
                throw IdentityException.badRequest("撤销条目重复；条目上限为 300");
            }
            normalized.add(value);
        }
        return List.copyOf(normalized);
    }

    private static boolean matchesRevokeContent(SpaceAclBatchRevokeResult saved, List<SpaceAclBatchRevokeItem> items) {
        if (saved.items() == null) {
            return false;
        }
        Set<SpaceAclBatchRevokeItem> savedItems = new HashSet<>();
        for (var item : saved.items()) {
            if (item == null || item.principalType() == null || item.permission() == null) {
                return false;
            }
            savedItems.add(new SpaceAclBatchRevokeItem(item.principalType(), item.principalId(), item.permission()));
        }
        return savedItems.equals(new HashSet<>(items));
    }

    @Transactional
    public void revoke(long spaceId, PrincipalType principalType, long principalId, String permission,
                       Long actorUserId, String requestId) {
        String normalizedPermission = normalizePermission(permission);
        boolean manage = PermissionService.PERM_MANAGE.equals(normalizedPermission);
        long actor = manage
                ? authorizer.requireGrantManage()
                : authorizer.requireSpaceManager(spaceId);
        Long effectiveActor = actorUserId == null ? actor : actorUserId;

        var previous = existing(Set.of(PermissionScope.principalKey(principalType, principalId)),
                spaceId, requestId, AuditScope.SPACE_ACL_REVOKE);
        if (previous != null) {
            return;
        }

        SpaceAclRecord before = mapper.lockAcl(spaceId, principalType.code(), principalId,
                normalizedPermission, reviewProperties.upcomingWindowDays());
        int removed = mapper.revokeAcl(spaceId, principalType.code(), principalId, normalizedPermission);
        if (removed == 1 && before != null && audit != null) {
            appendReviewEvent(before.getId(), before.getRevision(), effectiveActor, AuditScope.SPACE_ACL_REVOKE,
                    requestId, "REVOKED", before.getExpiresAt(), null, before.getReviewDueAt(), null);
        }
        // 撤销一条不存在的授权不改变状态，是幂等的，不报错；但仍留审计，
        // 因为"谁在什么时候试图撤销什么"本身就是需要可追溯的事实。
        String after = removed == 0 ? "{}"
                : json(new SingleRevokeAudit(spaceId, PermissionScope.principalKey(principalType, principalId),
                normalizedPermission, before == null ? List.of() : List.of(reviewGrantAudit(before))));
        auditSuccess(AuditScope.SPACE_ACL_REVOKE, requestId, effectiveActor, spaceId,
                "revoke", "{}", after);
    }

    @Transactional(readOnly = true)
    public List<SpaceAclSummary> list(long spaceId) {
        authorizer.requireSpaceManager(spaceId);
        return mapper.listAcl(spaceId, reviewProperties.upcomingWindowDays()).stream()
                .map(SpaceAclService::summary).toList();
    }

    /**
     * 统计这次授予中"因密级而当前不生效"的主体数（0 或 1——本接口一次只授一个主体）。
     *
     * <p>口径：主体有有效成员，且空间内存在密级高于这些成员最高 clearance 的 published
     * 文档时，计为一个受阻主体。这表示至少有一篇文档因密级无法访问，
     * 不表示所有文档都不可访问；无有效成员时不计入。部门或角色取成员的最高密级。
     */
    private long countClearanceBlocked(long spaceId, PrincipalType principalType, long principalId) {
        List<Long> userIds = mapper.userIdsForPrincipal(principalType.code(), principalId);
        if (userIds.isEmpty()) {
            return 0;
        }
        short best = 0;
        for (Long userId : userIds) {
            Short clearance = mapper.findUserClearance(userId);
            if (clearance != null && clearance > best) {
                best = clearance;
            }
        }
        return mapper.countDocumentsAboveClearance(spaceId, best) > 0 ? 1 : 0;
    }

    /**
     * 幂等重放：同一 requestId 已成功执行过则返回既有结果，不再写一次。
     */
    private SpaceAclGrantResult existing(Set<String> ignoredKeys, long spaceId, String requestId,
                                         AuditScope scope) {
        if (audit == null || requestId == null || requestId.isBlank()) {
            return null;
        }
        var previous = audit.existing(scope, requestId);
        if (previous == null) {
            return null;
        }
        log.debug("命中重复的授权请求: scope={} requestId={}", scope, requestId);
        List<SpaceAclSummary> acls = mapper.listAcl(spaceId, reviewProperties.upcomingWindowDays()).stream()
                .map(SpaceAclService::summary).toList();
        return new SpaceAclGrantResult(acls.isEmpty() ? null : acls.get(0), true, 0);
    }

    private static String normalizePermission(String permission) {
        if (permission == null || permission.isBlank()) {
            throw IdentityException.badRequest("permission 不能为空");
        }
        String normalized = permission.trim();
        if (GRANTABLE.contains(normalized) || PermissionService.PERM_MANAGE.equals(normalized)) {
            return normalized;
        }
        // 没有功能执行的权限位不能静默保存。
        throw IdentityException.badRequest(
                "权限位 " + normalized + " 不被支持，可授予的权限位仅为 view、download、edit、review、comment（manage 需 space:grant-manage）");
    }

    private void auditSuccess(AuditScope scope, String requestId, Long actorUserId, Long targetId,
                              String operation, String before, String after) {
        if (audit == null || requestId == null || requestId.isBlank()) {
            return;
        }
        audit.success(scope, requestId, actorUserId, targetId, operation, before, after);
    }

    private static SpaceAclSummary summary(SpaceAclRecord record) {
        if (record.getRevision() == null || record.getRevision() <= 0 || record.getReviewDueAt() == null
                || record.getActive() == null || record.getReviewStatus() == null
                || !Set.of("PENDING", "UPCOMING_REVIEW", "REVIEW_DUE", "CONFIRMED")
                .contains(record.getReviewStatus())) {
            throw new IllegalStateException("空间授权期限与复核状态读取不完整");
        }
        return new SpaceAclSummary(
                record.getId() == null ? 0L : record.getId(),
                record.getSpaceId(),
                record.principalTypeEnum(),
                record.getPrincipalId(),
                record.getPrincipalKey(),
                record.getPrincipalName(),
                record.getPermission(), record.getExpiresAt(), record.getReviewDueAt(), record.getLastReviewedAt(),
                record.getRevision(), record.getActive(), record.getReviewStatus());
    }

    private static String state(SpaceAclSummary acl) {
        return "{\"spaceId\":" + acl.spaceId() + ",\"principalKey\":\"" + acl.principalKey()
                + "\",\"permission\":\"" + acl.permission() + "\"}";
    }
}
