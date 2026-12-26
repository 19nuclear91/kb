package com.zhishiku.kb.app.auth.service;

import com.zhishiku.kb.app.auth.mapper.AuthorizationReviewMapper;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewFilter;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewItem;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewRow;
import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.config.AuthorizationReviewProperties;
import com.zhishiku.kb.app.query.QueryCursor;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.app.query.QueryPage;
import com.zhishiku.kb.app.query.QueryParameters;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 有界复核清单查询；每一页都重新验证独立资格与当前目标管理范围。
 */
@Service
@Transactional(readOnly = true, timeout = 5)
public class AuthorizationReviewQueryService {
    private static final String CURSOR_KIND = "authorization-review";
    private static final Set<String> AUTHORIZATION_TYPES = Set.of("SPACE_ACL", "DOCUMENT_ACL", "USER_ROLE");
    private static final Set<String> STATUSES = Set.of(
            "PENDING", "UPCOMING_REVIEW", "REVIEW_DUE", "CONFIRMED", "NOT_EVALUATED", "EXPIRED", "REVOKED");

    private final AuthorizationReviewMapper mapper;
    private final AdminQueryAccess access;
    private final PermissionService permissions;
    private final AuthorizationReviewProperties reviewProperties;

    @Autowired
    public AuthorizationReviewQueryService(AuthorizationReviewMapper mapper, AdminQueryAccess access,
                                           PermissionService permissions,
                                           AuthorizationReviewProperties reviewProperties) {
        this.mapper = mapper;
        this.access = access;
        this.permissions = permissions;
        this.reviewProperties = reviewProperties;
    }

    public QueryPage<AuthorizationReviewItem> list(Map<String, List<String>> input) {
        PermissionService.PrincipalHandle actor = access.require(Permission.AUTHORIZATION_REVIEW_READ);
        QueryParameters parameters = new QueryParameters(input, "type", "status", "limit", "cursor");
        String type = parameters.exactText("type", 32);
        String status = parameters.exactText("status", 32);
        if (type != null && !AUTHORIZATION_TYPES.contains(type)
                || status != null && !STATUSES.contains(status)) {
            throw QueryException.invalid();
        }

        boolean wantsSpaceAcls = type == null || "SPACE_ACL".equals(type);
        boolean wantsDocumentAcls = type == null || "DOCUMENT_ACL".equals(type);
        boolean wantsRoleBindings = type == null || "USER_ROLE".equals(type);
        boolean roleRead = actor.functionalPermissions().contains(Permission.IDENTITY_ROLE_READ.code());
        if ("USER_ROLE".equals(type) && !roleRead) {
            throw QueryException.forbidden();
        }
        boolean includeRoleBindings = wantsRoleBindings && roleRead;
        boolean globalSpaceManager = actor.functionalPermissions().contains(Permission.SPACE_MANAGE_ALL.code());
        QueryCursor cursor = QueryCursor.decode(parameters.cursor(), CURSOR_KIND);
        Map<String, Object> filters = QueryParameters.filters(
                "type", type,
                "status", status,
                "actorUserId", actor.userId());
        if (cursor != null) {
            cursor.verify(CURSOR_KIND, filters);
            if (cursor.position() == null || cursor.position() < 1L || cursor.position() > 3L) {
                throw QueryException.invalid();
            }
        }
        List<Long> manageableSpaceIds = wantsSpaceAcls || wantsDocumentAcls
                ? permissions.resolve(actor, PermissionService.PERM_MANAGE).visibleSpaceIdList().stream()
                        .distinct().sorted().toList()
                : List.of();
        int limit = parameters.limit();
        AuthorizationReviewFilter filter = new AuthorizationReviewFilter(type, status, actor.userId(),
                manageableSpaceIds, globalSpaceManager, wantsSpaceAcls, wantsDocumentAcls,
                includeRoleBindings, Permission.managementReviewCodes(),
                cursor == null ? null : cursor.id(), cursor == null ? null : Math.toIntExact(cursor.position()),
                reviewProperties.upcomingWindowDays(), limit + 1);
        List<AuthorizationReviewRow> rows = mapper.list(filter);
        boolean hasMore = rows.size() > limit;
        List<AuthorizationReviewRow> selected = rows.subList(0, Math.min(rows.size(), limit));
        List<AuthorizationReviewItem> items = selected.stream()
                .map(AuthorizationReviewRow::toItem)
                .toList();
        String nextCursor = hasMore
                ? QueryCursor.encode(CURSOR_KIND, filters, selected.getLast().grantId(), selected.getLast().sourceRank())
                : null;
        return new QueryPage<>(items, hasMore, nextCursor);
    }
}
