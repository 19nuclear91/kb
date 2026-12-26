package com.zhishiku.kb.app.auth.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.zhishiku.kb.app.auth.mapper.AuthorizationReviewCommandMapper;
import com.zhishiku.kb.app.auth.mapper.IdentityDepartmentMapper;
import com.zhishiku.kb.app.auth.mapper.RolePermissionMapper;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewCommandRequest;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewCommandResult;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewGrant;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewRoleBindingKey;
import com.zhishiku.kb.app.auth.model.IdentityAuditRecord;
import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.auth.model.RoleRecord;
import com.zhishiku.kb.app.config.AuthorizationReviewProperties;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.app.space.service.SpaceAuthorizer;
import com.zhishiku.kb.common.security.IdentityException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthorizationReviewCommandServiceTest {
    private static final OffsetDateTime EXPIRY = OffsetDateTime.parse("2027-12-01T00:00:00Z");
    private static final OffsetDateTime DUE = OffsetDateTime.parse("2027-01-01T00:00:00Z");
    private static final Set<String> REVIEWER = Set.of(Permission.AUTHORIZATION_REVIEW_ACT.code());
    private static final Set<String> ROLE_REVIEWER = Set.of(Permission.AUTHORIZATION_REVIEW_ACT.code(),
            Permission.IDENTITY_ROLE_READ.code(), Permission.IDENTITY_ROLE_ASSIGN.code());

    @Test
    void confirmUsesDatabaseRevisionAndLeavesAuthorizationExpiryUnchanged() throws Exception {
        Fixture fixture = new Fixture(REVIEWER);
        AuthorizationReviewGrant before = spaceGrant(41L, 4L, "view", true, EXPIRY, DUE, null);
        AuthorizationReviewGrant after = spaceGrant(41L, 5L, "view", true, EXPIRY,
                OffsetDateTime.parse("2027-06-01T00:00:00Z"), OffsetDateTime.parse("2026-12-26T12:00:00Z"));
        when(fixture.mapper.lockSpaceGrant(41L, 30)).thenReturn(before, after);
        when(fixture.mapper.confirmSpaceGrant(41L, 4L, 180)).thenReturn(1);
        when(fixture.mapper.appendReviewEvent("SPACE_ACL", 41L, 5L, 7L,
                AuditScope.AUTHORIZATION_REVIEW_DECISION.name(), "request-1", "CONFIRMED",
                EXPIRY, EXPIRY, DUE, after.reviewDueAt())).thenReturn(1);

        AuthorizationReviewCommandResult result = fixture.service.confirm("SPACE_ACL", 41L,
                new AuthorizationReviewCommandRequest(4L, 180), "request-1");

        assertThat(result.action()).isEqualTo("CONFIRMED");
        assertThat(result.revision()).isEqualTo(5L);
        assertThat(result.expiresAt()).isEqualTo(EXPIRY);
        assertThat(result.reviewDueAt()).isEqualTo(after.reviewDueAt());
        assertThat(result.reviewStatus()).isEqualTo("CONFIRMED");
        assertThat(result.replayed()).isFalse();
        verify(fixture.mapper).confirmSpaceGrant(41L, 4L, 180);
        verify(fixture.authorizer).requireSpaceManager(9L);
        verify(fixture.audit).appendSuccess(any(), org.mockito.ArgumentMatchers.eq("request-1"),
                org.mockito.ArgumentMatchers.eq(7L), org.mockito.ArgumentMatchers.eq(41L),
                org.mockito.ArgumentMatchers.eq("review-confirm"), any(), any());
        ArgumentCaptor<String> afterState = ArgumentCaptor.forClass(String.class);
        verify(fixture.audit).appendSuccess(any(), org.mockito.ArgumentMatchers.eq("request-1"),
                org.mockito.ArgumentMatchers.eq(7L), org.mockito.ArgumentMatchers.eq(41L),
                org.mockito.ArgumentMatchers.eq("review-confirm"), any(), afterState.capture());
        assertThat(OffsetDateTime.parse(new ObjectMapper().readTree(afterState.getValue())
                .path("expiresAt").asText())).isEqualTo(EXPIRY);
    }

    @Test
    void changingReviewCycleDoesNotChangeLastReviewedAtOrClaimConfirmation() {
        Fixture fixture = new Fixture(REVIEWER);
        AuthorizationReviewGrant before = spaceGrant(41L, 4L, "view", true, EXPIRY, DUE, null);
        AuthorizationReviewGrant after = spaceGrant(41L, 5L, "view", true, EXPIRY,
                OffsetDateTime.parse("2027-06-01T00:00:00Z"), null);
        when(fixture.mapper.lockSpaceGrant(41L, 30)).thenReturn(before, after);
        when(fixture.mapper.changeSpaceReviewCycle(41L, 4L, 180)).thenReturn(1);
        when(fixture.mapper.appendReviewEvent("SPACE_ACL", 41L, 5L, 7L,
                AuditScope.AUTHORIZATION_REVIEW_DECISION.name(), "cycle-request", "REVIEW_CYCLE_CHANGED",
                EXPIRY, EXPIRY, DUE, after.reviewDueAt())).thenReturn(1);

        AuthorizationReviewCommandResult result = fixture.service.changeReviewCycle("SPACE_ACL", 41L,
                new AuthorizationReviewCommandRequest(4L, 180), "cycle-request");

        assertThat(result.action()).isEqualTo("REVIEW_CYCLE_CHANGED");
        assertThat(result.lastReviewedAt()).isNull();
        assertThat(result.reviewStatus()).isEqualTo("PENDING");
        verify(fixture.mapper).changeSpaceReviewCycle(41L, 4L, 180);
        verify(fixture.mapper, never()).confirmSpaceGrant(anyLong(), anyLong(), anyInt());
        verify(fixture.audit).appendSuccess(any(), org.mockito.ArgumentMatchers.eq("cycle-request"),
                org.mockito.ArgumentMatchers.eq(7L), org.mockito.ArgumentMatchers.eq(41L),
                org.mockito.ArgumentMatchers.eq("review-cycle-change"), any(), any());
    }

    @Test
    void confirmRejectsExpiredGrantAndRevisionMismatchBeforeMutation() {
        Fixture fixture = new Fixture(REVIEWER);
        when(fixture.mapper.lockSpaceGrant(41L, 30))
                .thenReturn(spaceGrant(41L, 4L, "view", false, EXPIRY, DUE, null));

        assertThatThrownBy(() -> fixture.service.confirm("SPACE_ACL", 41L,
                new AuthorizationReviewCommandRequest(4L, 90), "expired-request"))
                .isInstanceOf(IdentityException.class);
        verify(fixture.mapper, never()).confirmSpaceGrant(anyLong(), anyLong(), anyInt());

        Fixture stale = new Fixture(REVIEWER);
        when(stale.mapper.lockSpaceGrant(41L, 30))
                .thenReturn(spaceGrant(41L, 5L, "view", true, EXPIRY, DUE, null));
        assertThatThrownBy(() -> stale.service.confirm("SPACE_ACL", 41L,
                new AuthorizationReviewCommandRequest(4L, 90), "stale-request"))
                .isInstanceOf(IdentityException.class);
        verify(stale.mapper, never()).confirmSpaceGrant(anyLong(), anyLong(), anyInt());
    }

    @Test
    void expirationRaceAndEventFailurePropagateWithoutAuditReceipt() {
        Fixture race = new Fixture(REVIEWER);
        when(race.mapper.lockSpaceGrant(41L, 30))
                .thenReturn(spaceGrant(41L, 4L, "view", true, EXPIRY, DUE, null));
        when(race.mapper.confirmSpaceGrant(41L, 4L, 365)).thenReturn(0);
        assertThatThrownBy(() -> race.service.confirm("SPACE_ACL", 41L,
                new AuthorizationReviewCommandRequest(4L, null), "race-request"))
                .isInstanceOf(IdentityException.class);
        verify(race.mapper, never()).appendReviewEvent(anyString(), anyLong(), anyLong(), anyLong(),
                anyString(), anyString(), anyString(), any(), any(), any(), any());
        verify(race.audit, never()).appendSuccess(any(), anyString(), anyLong(), anyLong(), anyString(), anyString(), anyString());

        Fixture eventFailure = new Fixture(REVIEWER);
        when(eventFailure.mapper.lockSpaceGrant(41L, 30)).thenReturn(
                spaceGrant(41L, 4L, "view", true, EXPIRY, DUE, null),
                spaceGrant(41L, 5L, "view", true, EXPIRY, DUE, DUE));
        when(eventFailure.mapper.confirmSpaceGrant(41L, 4L, 90)).thenReturn(1);
        when(eventFailure.mapper.appendReviewEvent(anyString(), anyLong(), anyLong(), anyLong(), anyString(),
                anyString(), anyString(), any(), any(), any(), any())).thenReturn(0);
        assertThatThrownBy(() -> eventFailure.service.confirm("SPACE_ACL", 41L,
                new AuthorizationReviewCommandRequest(4L, 90), "event-failure"))
                .isInstanceOf(IllegalStateException.class);
        verify(eventFailure.audit, never()).appendSuccess(any(), anyString(), anyLong(), anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void revokeManageRequiresBothSpaceAuthorityAndGrantManageAndRecordsRevokedState() {
        Fixture fixture = new Fixture(REVIEWER);
        AuthorizationReviewGrant grant = spaceGrant(41L, 4L, "manage", true, EXPIRY, DUE, null);
        when(fixture.mapper.lockSpaceGrant(41L, 30)).thenReturn(grant);
        when(fixture.mapper.revokeSpaceGrant(41L, 4L)).thenReturn(1);
        when(fixture.mapper.appendReviewEvent("SPACE_ACL", 41L, 4L, 7L,
                AuditScope.AUTHORIZATION_REVIEW_DECISION.name(), "revoke-request", "REVOKED",
                EXPIRY, null, DUE, null)).thenReturn(1);

        AuthorizationReviewCommandResult result = fixture.service.revoke("SPACE_ACL", 41L,
                new AuthorizationReviewCommandRequest(4L, null), "revoke-request");

        assertThat(result.authorizationStatus()).isEqualTo("REVOKED");
        assertThat(result.reviewStatus()).isEqualTo("NOT_EVALUATED");
        assertThat(result.expiresAt()).isNull();
        verify(fixture.authorizer).requireSpaceManager(9L);
        verify(fixture.authorizer).requireGrantManage();
    }

    @Test
    void roleRevokeUsesLifecycleAndManagementLocksAndProtectsLastAdministrator() {
        Fixture fixture = new Fixture(ROLE_REVIEWER);
        when(fixture.mapper.findRoleBindingKeyByGrantId(43L))
                .thenReturn(new AuthorizationReviewRoleBindingKey(7L, 2L));
        when(fixture.roles.lockRole(2L)).thenReturn(new RoleRecord(2L, "role", "角色"));
        AuthorizationReviewGrant grant = userRoleGrant(43L, 6L, 7L, 2L, true);
        when(fixture.mapper.lockUserRoleGrant(43L, Permission.managementReviewCodes(), 30)).thenReturn(grant);
        doThrow(IdentityException.conflict(com.zhishiku.kb.common.security.IdentityErrorCode.CONFLICT,
                "最后管理员保护")).when(fixture.management).requireAfter(any());

        assertThatThrownBy(() -> fixture.service.revoke("USER_ROLE", 43L,
                new AuthorizationReviewCommandRequest(6L, null), "role-revoke"))
                .isInstanceOf(IdentityException.class);

        verify(fixture.management).lock();
        verify(fixture.identities).lockLifecycleForUser(7L);
        verify(fixture.management).requireAfter(any());
        verify(fixture.mapper, never()).revokeUserRoleGrant(anyLong(), anyLong());
        verify(fixture.mapper, never()).appendReviewEvent(anyString(), anyLong(), anyLong(), anyLong(),
                anyString(), anyString(), anyString(), any(), any(), any(), any());
        verify(fixture.audit, never()).appendSuccess(any(), anyString(), anyLong(), anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void roleDecisionRequiresRoleReadAndAssignBeforeReadingTheBinding() {
        Fixture fixture = new Fixture(REVIEWER);

        assertThatThrownBy(() -> fixture.service.confirm("USER_ROLE", 43L,
                new AuthorizationReviewCommandRequest(6L, 90), "role-denied"))
                .isInstanceOf(QueryException.class);

        verify(fixture.mapper, never()).findRoleBindingKeyByGrantId(anyLong());
        verify(fixture.mapper, never()).lockUserRoleGrant(anyLong(), any(), anyInt());
    }

    @Test
    void reviewActIsRequiredBeforeIdempotencyOrGrantLookup() {
        Fixture fixture = new Fixture(REVIEWER);
        when(fixture.access.require(Permission.AUTHORIZATION_REVIEW_ACT)).thenThrow(QueryException.forbidden());

        assertThatThrownBy(() -> fixture.service.confirm("SPACE_ACL", 41L,
                new AuthorizationReviewCommandRequest(4L, 180), "denied-before-read"))
                .isInstanceOf(QueryException.class);

        var order = inOrder(fixture.access, fixture.mapper, fixture.audit);
        order.verify(fixture.access).require(Permission.AUTHORIZATION_REVIEW_ACT);
        verify(fixture.mapper, never()).lockRequest(anyString());
        verify(fixture.mapper, never()).lockSpaceGrant(anyLong(), anyInt());
        verify(fixture.audit, never()).existing(any(), anyString());
    }

    @Test
    void currentSpaceManagementIsCheckedBeforeReviewMutation() {
        Fixture fixture = new Fixture(REVIEWER);
        when(fixture.mapper.lockSpaceGrant(41L, 30))
                .thenReturn(spaceGrant(41L, 4L, "view", true, EXPIRY, DUE, null));
        doThrow(QueryException.forbidden()).when(fixture.authorizer).requireSpaceManager(9L);

        assertThatThrownBy(() -> fixture.service.confirm("SPACE_ACL", 41L,
                new AuthorizationReviewCommandRequest(4L, 180), "outside-space"))
                .isInstanceOf(QueryException.class);

        verify(fixture.mapper, never()).confirmSpaceGrant(anyLong(), anyLong(), anyInt());
        verify(fixture.mapper, never()).appendReviewEvent(anyString(), anyLong(), anyLong(), anyLong(),
                anyString(), anyString(), anyString(), any(), any(), any(), any());
        verify(fixture.audit, never()).appendSuccess(any(), anyString(), anyLong(), anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void matchingRequestReplaysOriginalReceiptAfterRecheckingCurrentDomainAccess() throws Exception {
        Fixture fixture = new Fixture(REVIEWER);
        AuthorizationReviewCommandResult stored = new AuthorizationReviewCommandResult("SPACE_ACL", 41L,
                "CONFIRMED", 4L, 365, 5L, 9L, null, null, null, "USER", 7L, "view", EXPIRY,
                DUE, DUE, "ACTIVE", "CONFIRMED", false);
        var json = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).writeValueAsString(stored);
        when(fixture.audit.existing(AuditScope.AUTHORIZATION_REVIEW_DECISION, "replay-request"))
                .thenReturn(auditRecord(stored, json, 7L));
        when(fixture.mapper.lockSpace(9L)).thenReturn(9L);

        AuthorizationReviewCommandResult replayed = fixture.service.confirm("SPACE_ACL", 41L,
                new AuthorizationReviewCommandRequest(4L, null), "replay-request");

        assertThat(replayed.replayed()).isTrue();
        assertThat(replayed.revision()).isEqualTo(5L);
        verify(fixture.authorizer).requireSpaceManager(9L);
        verify(fixture.mapper, never()).lockSpaceGrant(anyLong(), anyInt());
        verify(fixture.audit, never()).appendSuccess(any(), anyString(), anyLong(), anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void requestIdCannotBeReusedForAnotherTargetOrDecision() throws Exception {
        Fixture fixture = new Fixture(REVIEWER);
        AuthorizationReviewCommandResult stored = new AuthorizationReviewCommandResult("SPACE_ACL", 41L,
                "CONFIRMED", 4L, 365, 5L, 9L, null, null, null, "USER", 7L, "view", EXPIRY,
                DUE, DUE, "ACTIVE", "CONFIRMED", false);
        String json = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).writeValueAsString(stored);
        when(fixture.audit.existing(AuditScope.AUTHORIZATION_REVIEW_DECISION, "replay-request"))
                .thenReturn(auditRecord(stored, json, 7L));

        assertThatThrownBy(() -> fixture.service.confirm("SPACE_ACL", 42L,
                new AuthorizationReviewCommandRequest(4L, null), "replay-request"))
                .isInstanceOf(IdentityException.class);
        assertThatThrownBy(() -> fixture.service.confirm("SPACE_ACL", 41L,
                new AuthorizationReviewCommandRequest(4L, 90), "replay-request"))
                .isInstanceOf(IdentityException.class);
        assertThatThrownBy(() -> fixture.service.revoke("SPACE_ACL", 41L,
                new AuthorizationReviewCommandRequest(4L, null), "replay-request"))
                .isInstanceOf(IdentityException.class);
        verify(fixture.mapper, never()).lockSpaceGrant(anyLong(), anyInt());
    }

    @Test
    void commandMethodsCarryTransactionalBoundary() throws Exception {
        assertThat(AuthorizationReviewCommandService.class.getMethod("confirm", String.class, long.class,
                AuthorizationReviewCommandRequest.class, String.class).getAnnotation(Transactional.class)).isNotNull();
        assertThat(AuthorizationReviewCommandService.class.getMethod("changeReviewCycle", String.class, long.class,
                AuthorizationReviewCommandRequest.class, String.class).getAnnotation(Transactional.class)).isNotNull();
        assertThat(AuthorizationReviewCommandService.class.getMethod("revoke", String.class, long.class,
                AuthorizationReviewCommandRequest.class, String.class).getAnnotation(Transactional.class)).isNotNull();
    }

    private static IdentityAuditRecord auditRecord(AuthorizationReviewCommandResult result, String json, long actorId) {
        return new IdentityAuditRecord(1L, UUID.randomUUID(), AuditScope.AUTHORIZATION_REVIEW_DECISION.name(),
                "replay-request", actorId, AuditScope.AUTHORIZATION_REVIEW_DECISION.targetType(), result.grantId(),
                "review-confirm", "SUCCESS", "{}", json, null, Instant.EPOCH);
    }

    private static AuthorizationReviewGrant spaceGrant(long id, long revision, String permission, boolean active,
                                                       OffsetDateTime expiresAt, OffsetDateTime reviewDueAt,
                                                       OffsetDateTime lastReviewedAt) {
        return new AuthorizationReviewGrant("SPACE_ACL", id, revision, 9L, null, null, null,
                (short) 1, 7L, permission, expiresAt, reviewDueAt, lastReviewedAt, active,
                lastReviewedAt == null ? "PENDING" : "CONFIRMED");
    }

    private static AuthorizationReviewGrant userRoleGrant(long id, long revision, long userId, long roleId,
                                                          boolean active) {
        return new AuthorizationReviewGrant("USER_ROLE", id, revision, null, null, userId, roleId,
                null, null, null, null, DUE, null, active, "PENDING");
    }

    private static PermissionService.PrincipalHandle actor(long userId, Set<String> permissions) {
        var actor = mock(PermissionService.PrincipalHandle.class);
        when(actor.userId()).thenReturn(userId);
        when(actor.functionalPermissions()).thenReturn(permissions);
        return actor;
    }

    private static final class Fixture {
        private final AuthorizationReviewCommandMapper mapper = mock(AuthorizationReviewCommandMapper.class);
        private final IdentityDepartmentMapper identities = mock(IdentityDepartmentMapper.class);
        private final RolePermissionMapper roles = mock(RolePermissionMapper.class);
        private final ManagementInvariant management = mock(ManagementInvariant.class);
        private final AdminQueryAccess access = mock(AdminQueryAccess.class);
        private final SpaceAuthorizer authorizer = mock(SpaceAuthorizer.class);
        private final IdentityAuditService audit = mock(IdentityAuditService.class);
        private final AuthorizationReviewCommandService service;

        private Fixture(Set<String> permissions) {
            PermissionService.PrincipalHandle principal = actor(7L, permissions);
            when(access.require(Permission.AUTHORIZATION_REVIEW_ACT)).thenReturn(principal);
            service = new AuthorizationReviewCommandService(mapper, identities, roles, management, access,
                    authorizer, new AuthorizationReviewProperties(365, 365, 30), audit);
        }
    }
}
