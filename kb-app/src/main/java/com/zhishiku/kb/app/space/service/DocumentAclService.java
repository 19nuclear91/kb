package com.zhishiku.kb.app.space.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.auth.model.IdentityAuditRecord;
import com.zhishiku.kb.app.auth.service.AuditScope;
import com.zhishiku.kb.app.auth.service.IdentityAuditService;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.config.AuthorizationReviewProperties;
import com.zhishiku.kb.app.space.mapper.DocumentAclMapper;
import com.zhishiku.kb.app.space.model.DocumentAclDeadlineResult;
import com.zhishiku.kb.app.space.model.SpaceAclRecord;
import com.zhishiku.kb.app.space.web.dto.DocumentAclDeadlineRequest;
import com.zhishiku.kb.common.security.IdentityErrorCode;
import com.zhishiku.kb.common.security.IdentityException;
import com.zhishiku.kb.common.security.PermissionScope;
import com.zhishiku.kb.common.security.PrincipalType;
import com.zhishiku.kb.common.security.SpaceAclGrantResult;
import com.zhishiku.kb.common.security.SpaceAclSummary;
import com.zhishiku.kb.common.review.ReviewCommandBinding;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 文档级例外授权。
 *
 * <p><b>语义边界：例外只能扩权。</b>它把个别文档额外授予空间外的主体；
 * 无法收紧——"空间可见但某文档更严"需要 deny 语义，那是二期的事
 * （见 V1 迁移里 {@code kb_document_acl} 的注释）。因此在写路径上，
 * 一切表现为"试图缩小既有可见范围"的请求都必须被明确拒绝，
 * 而不是接受后什么都不发生。
 *
 * <p><b>鉴权依据是文档当前所属空间</b>，不是请求里声称的空间：调用方只能
 * 为自己可管理的空间内的文档开设例外。
 *
 * <p><b>跨变更约束（已兑付）</b>：文档迁移所属空间时<b>必须清理其遗留的例外 ACL</b>，
 * 这件事由 {@link DocumentRelocationService#relocate} 在搬迁的同一事务内完成——它按
 * {@code doc_id} 整体清空 {@code kb_document_acl}，并在回执与审计里给出被清除的条数与摘要。
 * 原因是例外授权的鉴权依据是"文档当前所属空间的管理资格"：搬迁后原空间的管理员不再
 * 有资格管理该文档，但其当初授出的例外记录仍然留在表里继续生效，那等于让一个已经
 * 失去资格的人保留了对文档的授权遗泽。
 *
 * <p>因此本服务的写路径<b>不需要</b>为搬迁做任何额外处理：搬迁之后 {@link #grant} 看到的
 * 已经是空的例外集合，而 {@link #requireOwningSpace} 查出的归属已经是目标空间，于是新的
 * 例外自然按目标空间的管理资格判定。<b>若将来新增任何修改 {@code kb_document.space_id}
 * 的入口</b>，它同样必须清理例外，否则这条约束就从"已兑付"退回"有漏洞"。
 */
@Service
public class DocumentAclService {

    private static final Logger log = LoggerFactory.getLogger(DocumentAclService.class);
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    /**
     * 文档例外只接受独立阅读、下载、编辑和发表评论；review 只能在空间授予。
     */
    private static final Set<String> GRANTABLE = Set.of(PermissionService.PERM_VIEW, PermissionService.PERM_DOWNLOAD,
            PermissionService.PERM_EDIT, PermissionService.PERM_COMMENT);

    private final DocumentAclMapper mapper;
    private final SpaceAuthorizer authorizer;
    private final IdentityAuditService audit;
    private final AuthorizationReviewProperties reviewProperties;

    public DocumentAclService(DocumentAclMapper mapper, SpaceAuthorizer authorizer) {
        this(mapper, authorizer, null, new AuthorizationReviewProperties(365, 365, 30));
    }

    public DocumentAclService(DocumentAclMapper mapper, SpaceAuthorizer authorizer,
                              IdentityAuditService audit) {
        this(mapper, authorizer, audit, new AuthorizationReviewProperties(365, 365, 30));
    }

    @Autowired
    public DocumentAclService(DocumentAclMapper mapper, SpaceAuthorizer authorizer,
                              IdentityAuditService audit, AuthorizationReviewProperties reviewProperties) {
        this.mapper = mapper;
        this.authorizer = authorizer;
        this.audit = audit;
        this.reviewProperties = reviewProperties;
    }

    @Transactional
    public SpaceAclGrantResult grant(long documentId, PrincipalType principalType, long principalId,
                                     String permission, Long actorUserId, String requestId) {
        return grant(documentId, principalType, principalId, permission, null, null, actorUserId, requestId);
    }

    @Transactional
    public SpaceAclGrantResult grant(long documentId, PrincipalType principalType, long principalId,
                                     String permission, OffsetDateTime requestedExpiry, Integer requestedReviewCycle,
                                     Long actorUserId, String requestId) {
        long spaceId = requireOwningSpaceForUpdate(documentId);
        long actor = authorizer.requireSpaceManager(spaceId);
        long effectiveActor = actorUserId == null ? actor : actorUserId;
        String normalizedPermission = requireWideningPermission(permission);
        String normalizedRequest = normalizeRequestId(requestId);
        GrantOptions options = grantOptions(requestedExpiry, requestedReviewCycle);
        String intent = grantIntent(documentId, principalType, principalId, normalizedPermission, options,
                requestedReviewCycle);

        mapper.lockRequest(AuditScope.DOC_ACL_GRANT.name() + ":" + normalizedRequest);
        IdentityAuditRecord previous = audit == null ? null : audit.existing(AuditScope.DOC_ACL_GRANT, normalizedRequest);
        if (previous != null) {
            if (!Objects.equals(previous.getActorUserId(), effectiveActor)
                    || !Objects.equals(previous.getTargetId(), documentId)
                    || !Objects.equals(previous.getBeforeState(), intent)) {
                throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
            }
            try {
                GrantAuditSnapshot saved = JSON.readValue(previous.getAfterState(), GrantAuditSnapshot.class);
                if (saved == null || !Objects.equals(saved.intent(), intent) || saved.documentId() != documentId
                        || saved.acl() == null) {
                    throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
                }
                return new SpaceAclGrantResult(saved.acl(), saved.alreadyGranted(),
                        saved.clearanceBlockedPrincipalCount());
            } catch (JsonProcessingException | IllegalArgumentException invalid) {
                throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
            }
        }

        if (principalType == PrincipalType.ROLE) {
            authorizer.requireRoleReference(principalId);
        }
        validateExpiry(options.expiresAt(), requireDatabaseTime());
        boolean changed = mapper.grantAclVersioned(documentId, principalType.code(), principalId,
                normalizedPermission, timestamp(options.expiresAt()), options.reviewCycleDays()) == 1;
        SpaceAclRecord record = mapper.findAcl(documentId, principalType.code(), principalId,
                normalizedPermission, reviewProperties.upcomingWindowDays());
        if (record == null) {
            if (options.expiresAt() != null) {
                validateExpiry(options.expiresAt(), requireDatabaseTime());
            }
            throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "例外授权状态已变化，请重新读取");
        }
        if (!Boolean.TRUE.equals(record.getActive())) {
            if (options.expiresAt() != null) {
                validateExpiry(options.expiresAt(), requireDatabaseTime());
            }
            throw IdentityException.conflict(IdentityErrorCode.INVALID_VERSION,
                    "例外授权已到期，请使用新的未来到期时间重新授予");
        }
        if (options.expiresAt() != null) {
            validateExpiry(options.expiresAt(), requireDatabaseTime());
        }
        SpaceAclSummary summary = summary(record);
        long blocked = changed ? countClearanceBlocked(documentId, principalType, principalId) : 0;
        if (changed) {
            appendGrantEvent(record, effectiveActor, normalizedRequest);
        }
        GrantAuditSnapshot snapshot = new GrantAuditSnapshot(intent, documentId, summary, !changed, blocked);
        appendAudit(AuditScope.DOC_ACL_GRANT, normalizedRequest, effectiveActor, documentId,
                "grant", intent, writeJson(snapshot));
        if (blocked > 0) {
            log.info("文档例外已写入但主体受密级限制: documentId={} principal={}",
                    documentId, record.getPrincipalKey());
        }
        return new SpaceAclGrantResult(summary, !changed, blocked);
    }

    @Transactional
    public DocumentAclDeadlineResult changeDeadline(long documentId, DocumentAclDeadlineRequest request,
                                                     String headerRequestId) {
        long actor = authorizer.requireSpaceManager(requireOwningSpaceForUpdate(documentId));
        String normalizedPermission = requireWideningPermission(request.permission());
        String requestId = normalizeRequestId(request.requestId() == null || request.requestId().isBlank()
                ? headerRequestId : request.requestId());
        Instant requestedExpiry = expiryInstant(request.expiresAt());
        String intent = deadlineIntent(documentId, request, normalizedPermission, requestedExpiry);
        AuditScope scope = AuditScope.DOC_ACL_DEADLINE_CHANGE;

        mapper.lockRequest(scope.name() + ":" + requestId);
        IdentityAuditRecord previous = audit == null ? null : audit.existing(scope, requestId);
        if (previous != null) {
            if (!Objects.equals(previous.getActorUserId(), actor) || !Objects.equals(previous.getTargetId(), documentId)) {
                throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
            }
            try {
                DeadlineAuditSnapshot saved = JSON.readValue(previous.getAfterState(), DeadlineAuditSnapshot.class);
                if (saved == null || !Objects.equals(saved.intent(), intent) || saved.documentId() != documentId
                        || saved.result() == null || saved.result().acl() == null) {
                    throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
                }
                return new DocumentAclDeadlineResult(saved.result().acl(), saved.result().changed(), true);
            } catch (JsonProcessingException | IllegalArgumentException invalid) {
                throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "请求标识已用于不同操作");
            }
        }

        validateExpiry(requestedExpiry, requireDatabaseTime());
        SpaceAclRecord before = mapper.findAcl(documentId, request.principalType().code(), request.principalId(),
                normalizedPermission, reviewProperties.upcomingWindowDays());
        if (before == null) {
            throw IdentityException.notFound("文档例外授权不存在");
        }
        if (Boolean.FALSE.equals(before.getActive())) {
            throw IdentityException.conflict(IdentityErrorCode.INVALID_VERSION,
                    "例外授权已到期，请通过新的授权请求重新授予");
        }
        if (!Objects.equals(before.getRevision(), request.expectedRevision())) {
            throw IdentityException.conflict(IdentityErrorCode.INVALID_VERSION,
                    "例外授权修订已变化，请重新读取后再修改期限");
        }
        String beforeState = state(documentId, summary(before));
        int updated = mapper.changeAclDeadline(documentId, request.principalType().code(), request.principalId(),
                normalizedPermission, request.expectedRevision(), timestamp(requestedExpiry));
        if (updated != 1) {
            if (requestedExpiry != null) {
                validateExpiry(requestedExpiry, requireDatabaseTime());
            }
            throw IdentityException.conflict(IdentityErrorCode.INVALID_VERSION,
                    "例外授权修订已变化或授权已到期，请重新读取");
        }
        SpaceAclRecord after = mapper.findAcl(documentId, request.principalType().code(), request.principalId(),
                normalizedPermission, reviewProperties.upcomingWindowDays());
        if (after == null) {
            throw IdentityException.conflict(IdentityErrorCode.CONFLICT, "例外授权状态已变化，请重新读取");
        }
        var result = new DocumentAclDeadlineResult(summary(after), true, false);
        appendReviewEvent(after.getId(), after.getRevision(), actor, scope, requestId, "EXPIRY_CHANGED",
                before.getExpiresAt(), after.getExpiresAt(), before.getReviewDueAt(), after.getReviewDueAt());
        appendAudit(scope, requestId, actor, documentId, "deadline-change", beforeState,
                writeJson(new DeadlineAuditSnapshot(intent, documentId, result)));
        return result;
    }

    @Transactional
    public void revoke(long documentId, PrincipalType principalType, long principalId, String permission,
                       Long actorUserId, String requestId) {
        long actor = authorizer.requireSpaceManager(requireOwningSpaceForUpdate(documentId));
        Long effectiveActor = actorUserId == null ? actor : actorUserId;

        String normalizedPermission = requireWideningPermission(permission);
        if (replay(AuditScope.DOC_ACL_REVOKE, documentId, requestId) != null) {
            return;
        }

        SpaceAclRecord before = mapper.lockAcl(documentId, principalType.code(), principalId,
                normalizedPermission, reviewProperties.upcomingWindowDays());
        int removed = mapper.revokeAcl(documentId, principalType.code(), principalId, normalizedPermission);
        if (removed == 1 && before != null && audit != null) {
            appendReviewEvent(before.getId(), before.getRevision(), actor, AuditScope.DOC_ACL_REVOKE,
                    requestId, "REVOKED", before.getExpiresAt(), null, before.getReviewDueAt(), null);
        }
        String after = removed == 0 ? "{}"
                : writeJson(new DocumentRevokeAudit(documentId,
                PermissionScope.principalKey(principalType, principalId), normalizedPermission,
                before == null ? List.of() : List.of(reviewGrantAudit(before))));
        auditSuccess(AuditScope.DOC_ACL_REVOKE, requestId, effectiveActor, documentId,
                "revoke", "{}", after);
    }

    @Transactional(readOnly = true)
    public List<SpaceAclSummary> list(long documentId) {
        authorizer.requireSpaceManager(requireOwningSpace(documentId));
        return mapper.listAcl(documentId, reviewProperties.upcomingWindowDays()).stream()
                .map(DocumentAclService::summary).toList();
    }

    /**
     * 例外授权的鉴权依据：文档<b>当前</b>所属空间的管理资格。
     *
     * <p>不接受调用方传入的空间 ID——否则管理员可以声称某文档属于自己管理的
     * 空间，从而对别人的文档开设例外。
     */
    private long requireOwningSpace(long documentId) {
        Long spaceId = mapper.findOwningSpaceId(documentId);
        if (spaceId == null) {
            throw IdentityException.notFound("文档不存在或已删除");
        }
        return spaceId;
    }

    private long requireOwningSpaceForUpdate(long documentId) {
        Long spaceId = mapper.lockOwningSpaceId(documentId);
        if (spaceId == null) {
            throw IdentityException.notFound("文档不存在或已删除");
        }
        return spaceId;
    }

    /**
     * 拒绝任何非扩权语义的权限位。
     *
     * <p>两层拒绝：{@code manage} 在文档级别没有意义（管理文档的授权名单不等于
     * 管理空间），{@code review} 仅在空间执行。若被静默接受，都会制造"授了权"的假象。
     * {@code comment} 例外只为该文档增加发表资格，不隐含 view 或足够密级。真正的"收紧"请求在
     * 本表结构里无法表达——本表只存授予，不存拒绝——所以这里的拒绝是语义层面的第一道闸。
     */
    public static String requireWideningPermission(String permission) {
        if (permission == null || permission.isBlank()) {
            throw IdentityException.badRequest("permission 不能为空");
        }
        String normalized = permission.trim();
        if (PermissionService.PERM_MANAGE.equals(normalized)) {
            throw IdentityException.badRequest(
                    "文档例外只能扩权，manage 不能用在文档级例外上；请改用 view、download、edit 或 comment");
        }
        if (!GRANTABLE.contains(normalized)) {
            throw IdentityException.badRequest(
                    "权限位 " + normalized + " 不被支持，文档例外可授予的权限位仅为 view、download、edit、comment");
        }
        return normalized;
    }

    private long countClearanceBlocked(long documentId, PrincipalType principalType, long principalId) {
        List<Long> userIds = userIdsForPrincipal(principalType, principalId);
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
        return mapper.countDocumentAboveClearance(documentId, best) > 0 ? 1 : 0;
    }

    /**
     * 主体展开：只为回执统计密级，因此按主体类型直接查用户。
     */
    private List<Long> userIdsForPrincipal(PrincipalType type, long principalId) {
        return switch (type) {
            case USER -> mapper.findUserClearance(principalId) == null ? List.of() : List.of(principalId);
            default -> mapper.listAclUserIds(type.code(), principalId);
        };
    }

    private SpaceAclGrantResult replay(AuditScope scope, long documentId, String requestId) {
        if (audit == null || requestId == null || requestId.isBlank()) {
            return null;
        }
        if (audit.existing(scope, requestId) == null) {
            return null;
        }
        List<SpaceAclSummary> acls = mapper.listAcl(documentId, reviewProperties.upcomingWindowDays()).stream()
                .map(DocumentAclService::summary).toList();
        return new SpaceAclGrantResult(acls.isEmpty() ? null : acls.get(0), true, 0);
    }

    private void auditSuccess(AuditScope scope, String requestId, Long actorUserId, Long targetId,
                              String operation, String before, String after) {
        if (audit == null || requestId == null || requestId.isBlank()) {
            return;
        }
        audit.success(scope, requestId, actorUserId, targetId, operation, before, after);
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

    private static OffsetDateTime timestamp(Instant value) {
        return value == null ? null : OffsetDateTime.ofInstant(value, ZoneOffset.UTC);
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
        Instant maximum = databaseNow.plus(reviewProperties.maximumGrantDays(), ChronoUnit.DAYS);
        if (expiresAt.isAfter(maximum)) {
            throw IdentityException.badRequest("授权期限超过服务端最大限时授权期限");
        }
    }

    private static String normalizeRequestId(String requestId) {
        String normalized = requestId == null ? "" : requestId.trim();
        if (normalized.isBlank()) {
            throw IdentityException.badRequest("缺少请求标识 X-Request-Id");
        }
        return normalized;
    }

    private static String grantIntent(long documentId, PrincipalType principalType, long principalId,
                                      String permission, GrantOptions options, Integer requestedReviewCycle) {
        return writeJson(new GrantIntent(documentId, principalType.name(), principalId, permission,
                options.expiresAt() == null ? null : options.expiresAt().toString(), requestedReviewCycle));
    }

    private static String deadlineIntent(long documentId, DocumentAclDeadlineRequest request,
                                         String permission, Instant expiresAt) {
        return writeJson(new DeadlineIntent(documentId, request.principalType().name(), request.principalId(),
                permission, request.expectedRevision(), expiresAt == null ? null : expiresAt.toString()));
    }

    private static String writeJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("文档例外授权回执无法序列化", e);
        }
    }

    private void appendAudit(AuditScope scope, String requestId, long actor, long documentId,
                             String operation, String beforeState, String afterState) {
        if (audit != null) {
            audit.appendSuccess(scope, requestId, actor, documentId, operation, beforeState, afterState);
        }
    }

    private void appendGrantEvent(SpaceAclRecord record, long actor, String requestId) {
        appendReviewEvent(record.getId(), record.getRevision(), actor, AuditScope.DOC_ACL_GRANT, requestId,
                "GRANTED", null, record.getExpiresAt(), null, record.getReviewDueAt());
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
            throw new IllegalStateException("文档例外授权复核事件写入失败");
        }
    }

    private static ReviewGrantAudit reviewGrantAudit(SpaceAclRecord record) {
        return new ReviewGrantAudit(record.getId(), record.getRevision(), record.principalTypeEnum().name(),
                record.getPrincipalId(), record.getPermission(), record.getExpiresAt(), record.getReviewDueAt(),
                record.getLastReviewedAt());
    }

    private record GrantOptions(Instant expiresAt, int reviewCycleDays) {
    }

    private record GrantIntent(long documentId, String principalType, long principalId, String permission,
                               String expiresAt, Integer requestedReviewCycleDays) {
    }

    private record DeadlineIntent(long documentId, String principalType, long principalId, String permission,
                                  long expectedRevision, String expiresAt) {
    }

    private record GrantAuditSnapshot(String intent, long documentId, SpaceAclSummary acl,
                                      boolean alreadyGranted, long clearanceBlockedPrincipalCount) {
    }

    private record DeadlineAuditSnapshot(String intent, long documentId, DocumentAclDeadlineResult result) {
    }

    private record DocumentRevokeAudit(
            long documentId,
            String principalKey,
            String permission,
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

    private static SpaceAclSummary summary(SpaceAclRecord record) {
        if (record.getSpaceId() == null || record.getRevision() == null || record.getRevision() <= 0
                || record.getReviewDueAt() == null || record.getActive() == null || record.getReviewStatus() == null
                || !Set.of("PENDING", "UPCOMING_REVIEW", "REVIEW_DUE", "CONFIRMED").contains(record.getReviewStatus())) {
            throw new IllegalStateException("文档例外期限与复核状态读取不完整");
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

    private static String state(long documentId, SpaceAclSummary acl) {
        return "{\"documentId\":" + documentId + ",\"principalKey\":\"" + acl.principalKey()
                + "\",\"permission\":\"" + acl.permission() + "\"}";
    }
}
