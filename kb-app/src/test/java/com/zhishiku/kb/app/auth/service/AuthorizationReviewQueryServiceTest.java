package com.zhishiku.kb.app.auth.service;

import com.zhishiku.kb.app.auth.mapper.AuthorizationReviewMapper;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewFilter;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewRow;
import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.config.AuthorizationReviewProperties;
import com.zhishiku.kb.app.query.QueryCursor;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.common.security.PermissionScope;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthorizationReviewQueryServiceTest {
    private static final OffsetDateTime DUE = OffsetDateTime.parse("2027-01-01T00:00:00Z");

    @Test
    void pageCursorCombinesGrantIdAndSourceRankAcrossAuthorizationTypes() {
        var mapper = mock(AuthorizationReviewMapper.class);
        var access = mock(AdminQueryAccess.class);
        var permissions = mock(PermissionService.class);
        var actor = handle(7L, Set.of(Permission.AUTHORIZATION_REVIEW_READ.code(), Permission.IDENTITY_ROLE_READ.code()));
        when(access.require(Permission.AUTHORIZATION_REVIEW_READ)).thenReturn(actor);
        when(permissions.resolve(actor, PermissionService.PERM_MANAGE))
                .thenReturn(PermissionScope.of(7L, (short) 0, List.of(3L, 9L, 3L), List.of()));
        when(mapper.list(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(
                row(10L, 1, "SPACE_ACL", "ACTIVE", "REVIEW_DUE"),
                row(11L, 3, "USER_ROLE", "EXPIRED", "REVIEW_DUE")),
                List.of(row(15L, 2, "DOCUMENT_ACL", "ACTIVE", "PENDING")));
        var service = service(mapper, access, permissions);

        var first = service.list(Map.of("limit", List.of("1")));

        assertThat(first.items()).hasSize(1);
        assertThat(first.items().getFirst().authorizationStatus()).isEqualTo("ACTIVE");
        assertThat(first.items().getFirst().reviewStatus()).isEqualTo("REVIEW_DUE");
        var decoded = QueryCursor.decode(first.nextCursor(), "authorization-review");
        assertThat(decoded.id()).isEqualTo(10L);
        assertThat(decoded.position()).isEqualTo(1L);

        var second = service.list(Map.of("limit", List.of("1"), "cursor", List.of(first.nextCursor())));

        assertThat(second.items()).singleElement().satisfies(item -> {
            assertThat(item.authorizationType()).isEqualTo("DOCUMENT_ACL");
            assertThat(item.authorizationStatus()).isEqualTo("ACTIVE");
            assertThat(item.reviewStatus()).isEqualTo("PENDING");
        });
        ArgumentCaptor<AuthorizationReviewFilter> filters = ArgumentCaptor.forClass(AuthorizationReviewFilter.class);
        verify(mapper, org.mockito.Mockito.times(2)).list(filters.capture());
        assertThat(filters.getAllValues().getFirst().manageableSpaceIds()).containsExactly(3L, 9L);
        assertThat(filters.getAllValues().getFirst().includeRoleBindings()).isTrue();
        assertThat(filters.getAllValues().get(1).afterGrantId()).isEqualTo(10L);
        assertThat(filters.getAllValues().get(1).afterSourceRank()).isEqualTo(1);
        assertThat(filters.getAllValues().get(1).fetch()).isEqualTo(2);
    }

    @Test
    void equalGrantIdsAcrossSourcesContinueBySourceRankWithoutSkippingRows() {
        var mapper = mock(AuthorizationReviewMapper.class);
        var access = mock(AdminQueryAccess.class);
        var permissions = mock(PermissionService.class);
        var actor = handle(7L, Set.of(Permission.AUTHORIZATION_REVIEW_READ.code(), Permission.IDENTITY_ROLE_READ.code()));
        when(access.require(Permission.AUTHORIZATION_REVIEW_READ)).thenReturn(actor);
        when(permissions.resolve(actor, PermissionService.PERM_MANAGE))
                .thenReturn(PermissionScope.of(7L, (short) 0, List.of(3L), List.of()));
        when(mapper.list(org.mockito.ArgumentMatchers.any())).thenReturn(
                List.of(row(50L, 1, "SPACE_ACL", "ACTIVE", "PENDING"),
                        row(50L, 2, "DOCUMENT_ACL", "ACTIVE", "PENDING")),
                List.of(row(50L, 2, "DOCUMENT_ACL", "ACTIVE", "PENDING"),
                        row(50L, 3, "USER_ROLE", "ACTIVE", "PENDING")),
                List.of(row(50L, 3, "USER_ROLE", "ACTIVE", "PENDING")));
        var service = service(mapper, access, permissions);

        var first = service.list(Map.of("limit", List.of("1")));
        var second = service.list(Map.of("limit", List.of("1"), "cursor", List.of(first.nextCursor())));
        var third = service.list(Map.of("limit", List.of("1"), "cursor", List.of(second.nextCursor())));

        assertThat(first.items()).singleElement().satisfies(item ->
                assertThat(item.authorizationType()).isEqualTo("SPACE_ACL"));
        assertThat(second.items()).singleElement().satisfies(item ->
                assertThat(item.authorizationType()).isEqualTo("DOCUMENT_ACL"));
        assertThat(third.items()).singleElement().satisfies(item ->
                assertThat(item.authorizationType()).isEqualTo("USER_ROLE"));
        assertThat(QueryCursor.decode(first.nextCursor(), "authorization-review").position()).isEqualTo(1L);
        assertThat(QueryCursor.decode(second.nextCursor(), "authorization-review").position()).isEqualTo(2L);
        assertThat(third.hasMore()).isFalse();
    }

    @Test
    void continuationRechecksManagedSpacesAndDoesNotExtendOldResourceQualification() {
        var mapper = mock(AuthorizationReviewMapper.class);
        var access = mock(AdminQueryAccess.class);
        var permissions = mock(PermissionService.class);
        var actor = handle(7L, Set.of(Permission.AUTHORIZATION_REVIEW_READ.code()));
        when(access.require(Permission.AUTHORIZATION_REVIEW_READ)).thenReturn(actor);
        when(permissions.resolve(actor, PermissionService.PERM_MANAGE))
                .thenReturn(PermissionScope.of(7L, (short) 0, List.of(3L, 9L), List.of()),
                        PermissionScope.of(7L, (short) 0, List.of(9L), List.of()));
        when(mapper.list(org.mockito.ArgumentMatchers.any())).thenReturn(
                List.of(row(10L, 1, "SPACE_ACL", "ACTIVE", "PENDING"),
                        row(12L, 1, "SPACE_ACL", "ACTIVE", "PENDING")),
                List.of(row(15L, 1, "SPACE_ACL", "ACTIVE", "PENDING")));
        var service = service(mapper, access, permissions);
        var first = service.list(Map.of("type", List.of("SPACE_ACL"), "limit", List.of("1")));

        var next = service.list(Map.of("type", List.of("SPACE_ACL"), "limit", List.of("1"),
                "cursor", List.of(first.nextCursor())));

        assertThat(next.items()).hasSize(1);
        ArgumentCaptor<AuthorizationReviewFilter> filter = ArgumentCaptor.forClass(AuthorizationReviewFilter.class);
        verify(mapper, org.mockito.Mockito.times(2)).list(filter.capture());
        assertThat(filter.getAllValues().get(1).manageableSpaceIds()).containsExactly(9L);
        assertThatThrownBy(() -> service.list(Map.of("type", List.of("DOCUMENT_ACL"), "limit", List.of("1"),
                "cursor", List.of(first.nextCursor())))).isInstanceOf(QueryException.class);
        verify(mapper, org.mockito.Mockito.times(2)).list(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void roleBindingQueryRequiresRoleReadWhileAllCategoryQueryOmitsUnavailableRoleScope() {
        var mapper = mock(AuthorizationReviewMapper.class);
        var access = mock(AdminQueryAccess.class);
        var permissions = mock(PermissionService.class);
        var actor = handle(7L, Set.of(Permission.AUTHORIZATION_REVIEW_READ.code()));
        when(access.require(Permission.AUTHORIZATION_REVIEW_READ)).thenReturn(actor);
        when(permissions.resolve(actor, PermissionService.PERM_MANAGE))
                .thenReturn(PermissionScope.of(7L, (short) 0, List.of(3L), List.of()));
        when(mapper.list(org.mockito.ArgumentMatchers.any())).thenReturn(List.of());
        var service = service(mapper, access, permissions);

        service.list(Map.of());

        ArgumentCaptor<AuthorizationReviewFilter> filter = ArgumentCaptor.forClass(AuthorizationReviewFilter.class);
        verify(mapper).list(filter.capture());
        assertThat(filter.getValue().includeRoleBindings()).isFalse();
        assertThatThrownBy(() -> service.list(Map.of("type", List.of("USER_ROLE"))))
                .isInstanceOfSatisfying(QueryException.class, error -> assertThat(error.status()).isEqualTo(403));
        verify(mapper, org.mockito.Mockito.times(1)).list(org.mockito.ArgumentMatchers.any());
        verify(permissions, org.mockito.Mockito.times(1)).resolve(actor, PermissionService.PERM_MANAGE);
    }

    @Test
    void invalidCategoryOrStatusFailsBeforeMapperRead() {
        var mapper = mock(AuthorizationReviewMapper.class);
        var access = mock(AdminQueryAccess.class);
        var permissions = mock(PermissionService.class);
        var actor = handle(7L, Set.of(Permission.AUTHORIZATION_REVIEW_READ.code()));
        when(access.require(Permission.AUTHORIZATION_REVIEW_READ)).thenReturn(actor);
        var service = service(mapper, access, permissions);

        assertThatThrownBy(() -> service.list(Map.of("type", List.of("role"))))
                .isInstanceOf(QueryException.class);
        assertThatThrownBy(() -> service.list(Map.of("status", List.of("ALL"))))
                .isInstanceOf(QueryException.class);
        verify(mapper, never()).list(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void reviewReadIsRequiredBeforeResolvingTargetManagementScope() {
        var mapper = mock(AuthorizationReviewMapper.class);
        var access = mock(AdminQueryAccess.class);
        var permissions = mock(PermissionService.class);
        when(access.require(Permission.AUTHORIZATION_REVIEW_READ)).thenThrow(QueryException.forbidden());
        var service = service(mapper, access, permissions);

        assertThatThrownBy(() -> service.list(Map.of("type", List.of("SPACE_ACL"))))
                .isInstanceOf(QueryException.class);

        verify(permissions, never()).resolve(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString());
        verify(mapper, never()).list(org.mockito.ArgumentMatchers.any());
    }

    private static AuthorizationReviewQueryService service(AuthorizationReviewMapper mapper,
                                                            AdminQueryAccess access,
                                                            PermissionService permissions) {
        return new AuthorizationReviewQueryService(mapper, access, permissions,
                new AuthorizationReviewProperties(365, 365, 30));
    }

    private static PermissionService.PrincipalHandle handle(long userId, Set<String> codes) {
        var actor = mock(PermissionService.PrincipalHandle.class);
        when(actor.userId()).thenReturn(userId);
        when(actor.functionalPermissions()).thenReturn(codes);
        return actor;
    }

    private static AuthorizationReviewRow row(long grantId, int sourceRank, String type,
                                              String authorizationStatus, String reviewStatus) {
        return new AuthorizationReviewRow(sourceRank, type, grantId, 3L, 9L,
                "DOCUMENT_ACL".equals(type) ? grantId : null, "USER_ROLE".equals(type) ? 44L : null,
                "USER_ROLE".equals(type) ? 2L : null, "SPACE_ACL".equals(type) ? "USER" : null,
                "SPACE_ACL".equals(type) ? 44L : null, "SPACE_ACL".equals(type) ? "view" : null,
                null, DUE, null, authorizationStatus, reviewStatus);
    }
}
