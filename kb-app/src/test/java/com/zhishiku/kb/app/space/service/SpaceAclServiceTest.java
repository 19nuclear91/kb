package com.zhishiku.kb.app.space.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.auth.mapper.PermissionMapper;
import com.zhishiku.kb.app.auth.model.IdentityAuditRecord;
import com.zhishiku.kb.app.auth.service.AuditScope;
import com.zhishiku.kb.app.auth.service.IdentityAuditService;
import com.zhishiku.kb.app.auth.service.IdentityManagementAuthorizer;
import com.zhishiku.kb.app.auth.service.IdentityService;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.config.AuthorizationReviewProperties;
import com.zhishiku.kb.app.space.mapper.SpaceMapper;
import com.zhishiku.kb.app.space.model.SpaceAclRecord;
import com.zhishiku.kb.app.space.model.SpaceAclBatchGrantResult;
import com.zhishiku.kb.app.space.model.SpaceAclBatchRevokeItem;
import com.zhishiku.kb.app.space.model.SpaceAclBatchRevokeResult;
import com.zhishiku.kb.app.space.model.SpaceAclPrincipal;
import com.zhishiku.kb.app.space.web.dto.SpaceAclDeadlineRequest;
import com.zhishiku.kb.common.security.IdentityException;
import com.zhishiku.kb.common.security.PrincipalType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class SpaceAclServiceTest {

    private static final long SPACE = 1L;
    private static final long ADMIN = 1L;
    private static final long DEPT_RESEARCH = 2L;
    private static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");

    private SpaceMapper mapper;
    private SpaceAuthorizer authorizer;
    private IdentityAuditService audit;
    private SpaceAclService service;

    @BeforeEach
    void setUp() {
        mapper = mock(SpaceMapper.class);
        authorizer = mock(SpaceAuthorizer.class);
        audit = mock(IdentityAuditService.class);
        when(mapper.databaseTime()).thenReturn(NOW);
        when(mapper.grantAclVersioned(anyLong(), anyShort(), anyLong(), anyString(),
                ArgumentMatchers.nullable(OffsetDateTime.class), ArgumentMatchers.anyInt())).thenReturn(1);
        when(mapper.findAcl(anyLong(), anyShort(), anyLong(), anyString(), ArgumentMatchers.anyInt()))
                .thenAnswer(call -> acl(call.getArgument(0), call.getArgument(1), call.getArgument(2),
                        call.getArgument(3)));
        when(mapper.lockAcl(anyLong(), anyShort(), anyLong(), anyString(), ArgumentMatchers.anyInt()))
                .thenAnswer(call -> acl(call.getArgument(0), call.getArgument(1), call.getArgument(2),
                        call.getArgument(3)));
        when(mapper.appendAuthorizationReviewEvent(anyLong(), anyLong(), anyLong(), anyString(), anyString(),
                anyString(), ArgumentMatchers.nullable(OffsetDateTime.class),
                ArgumentMatchers.nullable(OffsetDateTime.class), ArgumentMatchers.nullable(OffsetDateTime.class),
                ArgumentMatchers.nullable(OffsetDateTime.class))).thenReturn(1);
        service = new SpaceAclService(mapper, authorizer, audit);
    }

    @Test
    @DisplayName("白名单外的权限位返回参数错误且不写入记录")
    void rejectingUnexecutedPermissionBitWritesNothing() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);

        for (String bit : List.of("approve", "Comment", "comment-all")) {
            assertThatThrownBy(() -> service.grant(SPACE, PrincipalType.DEPT, DEPT_RESEARCH,
                    bit, null, "req-1"))
                    .isInstanceOf(IdentityException.class)
                    .hasMessageContaining("不被支持");
        }
        verify(mapper, never()).grantAclVersioned(anyLong(), anyShort(), anyLong(), anyString(),
                ArgumentMatchers.any(), ArgumentMatchers.anyInt());
    }

    @Test
    @DisplayName("空间 comment 可授给用户、角色或部门并独立撤销，不需要 manage 授出资格")
    void commentCanBeGrantedAndRevokedForAllPrincipalTypes() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        for (PrincipalType type : PrincipalType.values()) {
            var granted = service.grant(SPACE, type, DEPT_RESEARCH, "comment", null, "comment-" + type);
            assertThat(granted.acl().permission()).isEqualTo("comment");
            verify(mapper).grantAclVersioned(eq(SPACE), eq(type.code()), eq(DEPT_RESEARCH), eq("comment"),
                    ArgumentMatchers.isNull(), eq(365));
            service.revoke(SPACE, type, DEPT_RESEARCH, "comment", null, "uncomment-" + type);
            verify(mapper).revokeAcl(SPACE, type.code(), DEPT_RESEARCH, "comment");
        }
        verify(authorizer, never()).requireGrantManage();
    }

    @Test
    @DisplayName("授予 view 或 review 只写该权限位，既有授权不会被自动补授 comment")
    void otherGrantsNeverImplyComment() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        for (String bit : List.of("view", "download", "edit", "review")) {
            service.grant(SPACE, PrincipalType.USER, 8, bit, null, "grant-" + bit);
        }
        verify(mapper, never()).grantAclVersioned(anyLong(), anyShort(), anyLong(), eq("comment"),
                ArgumentMatchers.any(), ArgumentMatchers.anyInt());
    }

    @Test
    @DisplayName("空间 review 可授给用户、角色或部门并独立撤销")
    void reviewCanBeGrantedAndRevokedForAllPrincipalTypes() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        for (PrincipalType type : PrincipalType.values()) {
            var granted = service.grant(SPACE, type, DEPT_RESEARCH, "review", null, "grant-" + type);
            assertThat(granted.acl().permission()).isEqualTo("review");
            verify(mapper).grantAclVersioned(eq(SPACE), eq(type.code()), eq(DEPT_RESEARCH), eq("review"),
                    ArgumentMatchers.isNull(), eq(365));
            service.revoke(SPACE, type, DEPT_RESEARCH, "review", null, "revoke-" + type);
            verify(mapper).revokeAcl(SPACE, type.code(), DEPT_RESEARCH, "review");
        }
        verify(authorizer, never()).requireGrantManage();
    }

    @Test
    @DisplayName("仅持空间 manage 的操作者授出 manage 被拒绝")
    void spaceManagerMayNotGrantManage() {
        when(authorizer.requireGrantManage())
                .thenThrow(IdentityException.forbidden("该操作仅限全局身份管理员"));

        assertThatThrownBy(() -> service.grant(SPACE, PrincipalType.DEPT, DEPT_RESEARCH,
                PermissionService.PERM_MANAGE, null, "req-2"))
                .isInstanceOf(IdentityException.class);
        verify(mapper, never()).grantAclVersioned(anyLong(), anyShort(), anyLong(), anyString(),
                ArgumentMatchers.any(), ArgumentMatchers.anyInt());
    }

    @Test
    @DisplayName("全局管理员授出 manage 成功")
    void globalManagerMayGrantManage() {
        when(authorizer.requireGrantManage()).thenReturn(ADMIN);
        when(mapper.userIdsForPrincipal(PrincipalType.DEPT.code(), DEPT_RESEARCH))
                .thenReturn(List.of(1L));
        when(mapper.findUserClearance(1L)).thenReturn((short) 2);
        when(mapper.countDocumentsAboveClearance(SPACE, (short) 2)).thenReturn(0L);

        var result = service.grant(SPACE, PrincipalType.DEPT, DEPT_RESEARCH,
                PermissionService.PERM_MANAGE, null, "req-3");

        assertThat(result.alreadyGranted()).isFalse();
        verify(mapper).grantAclVersioned(eq(SPACE), eq(PrincipalType.DEPT.code()), eq(DEPT_RESEARCH),
                eq(PermissionService.PERM_MANAGE), ArgumentMatchers.isNull(), eq(365));
        verify(audit).appendSuccess(eq(AuditScope.SPACE_ACL_GRANT), eq("req-3"), eq(ADMIN), eq(SPACE),
                eq("grant"), anyString(), anyString());
    }

    @Test
    @DisplayName("主体密级不足时回执计数为 1，但授权记录仍被写入")
    void clearanceBlockedPrincipalIsReportedButStillGranted() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        when(mapper.userIdsForPrincipal(PrincipalType.DEPT.code(), DEPT_RESEARCH))
                .thenReturn(List.of(2L));
        // 研发中心最低成员密级 1，而空间内有密级 2 的文档
        when(mapper.findUserClearance(2L)).thenReturn((short) 1);
        when(mapper.countDocumentsAboveClearance(SPACE, (short) 1)).thenReturn(2L);

        var result = service.grant(SPACE, PrincipalType.DEPT, DEPT_RESEARCH, "view", null, "req-4");

        assertThat(result.clearanceBlockedPrincipalCount()).isEqualTo(1L);
        verify(mapper).grantAclVersioned(eq(SPACE), eq(PrincipalType.DEPT.code()), eq(DEPT_RESEARCH), eq("view"),
                ArgumentMatchers.isNull(), eq(365));
    }

    @Test
    @DisplayName("重复授予同一条授权是幂等的，只落一条记录且不返回失败")
    void repeatedGrantIsIdempotent() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        when(mapper.grantAclVersioned(SPACE, PrincipalType.DEPT.code(), DEPT_RESEARCH, "edit", null, 365)).thenReturn(0);

        var result = service.grant(SPACE, PrincipalType.DEPT, DEPT_RESEARCH, "edit", null, "req-5");

        assertThat(result.alreadyGranted()).isTrue();
        verify(mapper).grantAclVersioned(SPACE, PrincipalType.DEPT.code(), DEPT_RESEARCH, "edit", null, 365);
    }

    @Test
    void limitedGrantUsesDatabaseTimeCycleAndReturnsThePersistedDeadline() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        OffsetDateTime expiry = OffsetDateTime.ofInstant(NOW.plusSeconds(120L * 24 * 60 * 60), ZoneOffset.UTC);
        var saved = acl(SPACE, PrincipalType.USER.code(), 8, "view");
        saved.setExpiresAt(expiry);
        saved.setReviewDueAt(OffsetDateTime.ofInstant(NOW.plusSeconds(90L * 24 * 60 * 60), ZoneOffset.UTC));
        saved.setRevision(4L);
        when(mapper.findAcl(SPACE, PrincipalType.USER.code(), 8, "view", 30)).thenReturn(saved);

        var result = service.grant(SPACE, PrincipalType.USER, 8, "view", expiry, 90, null, "limited-grant");

        assertThat(result.alreadyGranted()).isFalse();
        assertThat(result.acl().expiresAt()).isEqualTo(expiry);
        assertThat(result.acl().reviewDueAt()).isEqualTo(saved.getReviewDueAt());
        assertThat(result.acl().revision()).isEqualTo(4L);
        verify(mapper).grantAclVersioned(SPACE, PrincipalType.USER.code(), 8, "view", expiry, 90);
        verify(mapper).appendAuthorizationReviewEvent(eq(saved.getId()), eq(4L), eq(ADMIN),
                eq(AuditScope.SPACE_ACL_GRANT.name()), eq("limited-grant"), eq("GRANTED"),
                ArgumentMatchers.isNull(), eq(expiry), ArgumentMatchers.isNull(), eq(saved.getReviewDueAt()));
        verify(mapper, times(2)).databaseTime();
    }

    @Test
    void batchGrantAppliesOneDeadlineAndReviewCycleToEveryNewEntry() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        OffsetDateTime expiry = OffsetDateTime.ofInstant(NOW.plusSeconds(120L * 24 * 60 * 60), ZoneOffset.UTC);
        OffsetDateTime reviewDueAt = expiry;
        when(mapper.findAcl(anyLong(), anyShort(), anyLong(), anyString(), eq(30)))
                .thenAnswer(call -> {
                    var record = acl(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3));
                    record.setExpiresAt(expiry);
                    record.setReviewDueAt(reviewDueAt);
                    return record;
                });
        var principals = List.of(new SpaceAclPrincipal(PrincipalType.USER, 8),
                new SpaceAclPrincipal(PrincipalType.DEPT, 3));

        var result = service.grantBatch(SPACE, principals, List.of("view"), expiry, 180, "batch-deadline");

        assertThat(result.expiresAt()).isEqualTo(expiry);
        assertThat(result.reviewCycleDays()).isEqualTo(180);
        assertThat(result.items()).allSatisfy(item -> {
            assertThat(item.expiresAt()).isEqualTo(expiry);
            assertThat(item.reviewDueAt()).isEqualTo(reviewDueAt);
        });
        verify(mapper, times(2)).grantAclVersioned(anyLong(), anyShort(), anyLong(), eq("view"), eq(expiry), eq(180));
        verify(mapper, times(2)).appendAuthorizationReviewEvent(anyLong(), anyLong(), eq(ADMIN),
                eq(AuditScope.SPACE_ACL_BATCH_GRANT.name()), eq("batch-deadline"), eq("GRANTED"),
                ArgumentMatchers.isNull(), eq(expiry), ArgumentMatchers.isNull(), eq(reviewDueAt));
    }

    @Test
    void repeatGrantWithDifferentDeadlineLeavesAnActiveGrantAndItsReviewStateUntouched() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        OffsetDateTime requestedExpiry = OffsetDateTime.ofInstant(NOW.plusSeconds(200L * 24 * 60 * 60), ZoneOffset.UTC);
        OffsetDateTime existingExpiry = OffsetDateTime.ofInstant(NOW.plusSeconds(100L * 24 * 60 * 60), ZoneOffset.UTC);
        OffsetDateTime existingReviewDueAt = OffsetDateTime.ofInstant(NOW.plusSeconds(80L * 24 * 60 * 60), ZoneOffset.UTC);
        var existing = acl(SPACE, PrincipalType.USER.code(), 8, "view");
        existing.setExpiresAt(existingExpiry);
        existing.setReviewDueAt(existingReviewDueAt);
        existing.setRevision(3L);
        when(mapper.grantAclVersioned(SPACE, PrincipalType.USER.code(), 8, "view", requestedExpiry, 90))
                .thenReturn(0);
        when(mapper.findAcl(SPACE, PrincipalType.USER.code(), 8, "view", 30)).thenReturn(existing);

        var result = service.grant(SPACE, PrincipalType.USER, 8, "view", requestedExpiry, 90,
                null, "duplicate-with-new-expiry");

        assertThat(result.alreadyGranted()).isTrue();
        assertThat(result.acl().expiresAt()).isEqualTo(existingExpiry);
        assertThat(result.acl().reviewDueAt()).isEqualTo(existingReviewDueAt);
        assertThat(result.acl().revision()).isEqualTo(3L);
        verify(mapper, never()).appendAuthorizationReviewEvent(anyLong(), anyLong(), anyLong(), anyString(),
                anyString(), anyString(), ArgumentMatchers.nullable(OffsetDateTime.class),
                ArgumentMatchers.nullable(OffsetDateTime.class), ArgumentMatchers.nullable(OffsetDateTime.class),
                ArgumentMatchers.nullable(OffsetDateTime.class));
    }

    @Test
    void expiredGrantReactivationUsesNewRevisionAndDoesNotReuseOldReviewConfirmation() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        OffsetDateTime expiry = OffsetDateTime.ofInstant(NOW.plusSeconds(180L * 24 * 60 * 60), ZoneOffset.UTC);
        var reactivated = acl(SPACE, PrincipalType.USER.code(), 8, "view");
        reactivated.setExpiresAt(expiry);
        reactivated.setReviewDueAt(OffsetDateTime.ofInstant(NOW.plusSeconds(90L * 24 * 60 * 60), ZoneOffset.UTC));
        reactivated.setLastReviewedAt(null);
        reactivated.setRevision(2L);
        when(mapper.findAcl(SPACE, PrincipalType.USER.code(), 8, "view", 30)).thenReturn(reactivated);

        var result = service.grant(SPACE, PrincipalType.USER, 8, "view", expiry, 90, null, "new-grant-intent");

        assertThat(result.acl().revision()).isEqualTo(2L);
        assertThat(result.acl().lastReviewedAt()).isNull();
        verify(mapper).grantAclVersioned(SPACE, PrincipalType.USER.code(), 8, "view", expiry, 90);
    }

    @Test
    void finiteExpiryMustRemainFutureAtTheFinalDatabaseCheck() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        OffsetDateTime expiry = OffsetDateTime.ofInstant(NOW.plusSeconds(60), ZoneOffset.UTC);
        when(mapper.databaseTime()).thenReturn(NOW, NOW.plusSeconds(60));

        assertThatThrownBy(() -> service.grant(SPACE, PrincipalType.USER, 8, "view", expiry, 90,
                null, "expires-during-write"))
                .isInstanceOfSatisfying(IdentityException.class,
                        error -> assertThat(error.httpStatus()).isEqualTo(400));

        verify(mapper).grantAclVersioned(SPACE, PrincipalType.USER.code(), 8, "view", expiry, 90);
        verify(audit, never()).appendSuccess(eq(AuditScope.SPACE_ACL_GRANT), anyString(), anyLong(), anyLong(),
                anyString(), anyString(), anyString());
    }

    @Test
    void deadlineChangeRequiresCurrentRevisionAndKeepsReviewConfirmation() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        OffsetDateTime priorReview = OffsetDateTime.ofInstant(NOW.minusSeconds(5L * 24 * 60 * 60), ZoneOffset.UTC);
        OffsetDateTime originalReviewDue = OffsetDateTime.ofInstant(NOW.plusSeconds(200L * 24 * 60 * 60), ZoneOffset.UTC);
        OffsetDateTime expiry = OffsetDateTime.ofInstant(NOW.plusSeconds(100L * 24 * 60 * 60), ZoneOffset.UTC);
        var before = acl(SPACE, PrincipalType.USER.code(), 8, "view");
        before.setLastReviewedAt(priorReview);
        before.setReviewDueAt(originalReviewDue);
        before.setRevision(3L);
        var after = acl(SPACE, PrincipalType.USER.code(), 8, "view");
        after.setExpiresAt(expiry);
        after.setLastReviewedAt(priorReview);
        after.setReviewDueAt(expiry);
        after.setRevision(4L);
        when(mapper.findAcl(SPACE, PrincipalType.USER.code(), 8, "view", 30)).thenReturn(before, after);
        when(mapper.changeAclDeadline(SPACE, PrincipalType.USER.code(), 8, "view", 3L, expiry)).thenReturn(1);

        var request = new SpaceAclDeadlineRequest(PrincipalType.USER, 8, "view", 3L, expiry, "deadline-change");
        var result = service.changeDeadline(SPACE, request, "deadline-change");

        assertThat(result.changed()).isTrue();
        assertThat(result.acl().revision()).isEqualTo(4L);
        assertThat(result.acl().expiresAt()).isEqualTo(expiry);
        assertThat(result.acl().reviewDueAt()).isEqualTo(expiry);
        assertThat(result.acl().lastReviewedAt()).isEqualTo(priorReview);
        verify(mapper).changeAclDeadline(SPACE, PrincipalType.USER.code(), 8, "view", 3L, expiry);
        verify(mapper).appendAuthorizationReviewEvent(eq(after.getId()), eq(4L), eq(ADMIN),
                eq(AuditScope.SPACE_ACL_DEADLINE_CHANGE.name()), eq("deadline-change"), eq("EXPIRY_CHANGED"),
                ArgumentMatchers.isNull(), eq(expiry), eq(originalReviewDue), eq(expiry));
        verify(audit).appendSuccess(eq(AuditScope.SPACE_ACL_DEADLINE_CHANGE), eq("deadline-change"), eq(ADMIN),
                eq(SPACE), eq("deadline-change"), anyString(), anyString());
    }

    @Test
    void deadlineChangeRejectsStaleRevisionBeforeWriting() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        var before = acl(SPACE, PrincipalType.USER.code(), 8, "view");
        before.setRevision(4L);
        when(mapper.findAcl(SPACE, PrincipalType.USER.code(), 8, "view", 30)).thenReturn(before);
        var request = new SpaceAclDeadlineRequest(PrincipalType.USER, 8, "view", 3L, null, "stale-deadline");

        assertThatThrownBy(() -> service.changeDeadline(SPACE, request, "stale-deadline"))
                .isInstanceOfSatisfying(IdentityException.class,
                        error -> assertThat(error.httpStatus()).isEqualTo(409));

        verify(mapper, never()).changeAclDeadline(anyLong(), anyShort(), anyLong(), anyString(),
                ArgumentMatchers.anyLong(), ArgumentMatchers.nullable(OffsetDateTime.class));
        verify(audit, never()).appendSuccess(eq(AuditScope.SPACE_ACL_DEADLINE_CHANGE), anyString(), anyLong(),
                anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("撤销后审计仍可查，且记录被移除的主体与权限位")
    void revokeAuditsRemovedPrincipalAndPermission() throws Exception {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        when(mapper.revokeAcl(SPACE, PrincipalType.DEPT.code(), DEPT_RESEARCH, "view")).thenReturn(1);

        service.revoke(SPACE, PrincipalType.DEPT, DEPT_RESEARCH, "view", null, "req-6");

        verify(mapper).revokeAcl(SPACE, PrincipalType.DEPT.code(), DEPT_RESEARCH, "view");
        verify(mapper).appendAuthorizationReviewEvent(anyLong(), eq(1L), eq(ADMIN),
                eq(AuditScope.SPACE_ACL_REVOKE.name()), eq("req-6"), eq("REVOKED"),
                ArgumentMatchers.isNull(), ArgumentMatchers.isNull(), any(OffsetDateTime.class),
                ArgumentMatchers.isNull());
        verify(audit).success(eq(AuditScope.SPACE_ACL_REVOKE), eq("req-6"), eq(ADMIN), eq(SPACE),
                eq("revoke"), anyString(),
                ArgumentMatchers.contains("\"principalKey\":\"3:2\""));
        ArgumentCaptor<String> after = ArgumentCaptor.forClass(String.class);
        verify(audit).success(eq(AuditScope.SPACE_ACL_REVOKE), eq("req-6"), eq(ADMIN), eq(SPACE),
                eq("revoke"), anyString(), after.capture());
        assertThat(new ObjectMapper().readTree(after.getValue()).path("reviewGrants")).hasSize(1);
    }

    @Test
    @DisplayName("撤销不存在的授权不报错，是幂等的")
    void revokingAMissingGrantDoesNotFail() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        when(mapper.revokeAcl(SPACE, PrincipalType.DEPT.code(), DEPT_RESEARCH, "view")).thenReturn(0);

        service.revoke(SPACE, PrincipalType.DEPT, DEPT_RESEARCH, "view", null, "req-7");

        verify(audit).success(eq(AuditScope.SPACE_ACL_REVOKE), eq("req-7"), eq(ADMIN), eq(SPACE),
                eq("revoke"), anyString(), anyString());
    }

    @Test
    @DisplayName("列出授权需要该空间的 manage")
    void listingRequiresManage() {
        when(authorizer.requireSpaceManager(SPACE))
                .thenThrow(IdentityException.forbidden("无权管理该空间"));

        assertThatThrownBy(() -> service.list(SPACE)).isInstanceOf(IdentityException.class);
        verify(mapper, never()).listAcl(anyLong(), ArgumentMatchers.anyInt());
    }

    @Test
    @DisplayName("断言记录被移除的主体与权限位：撤销响应包含主体键")
    void revokeStateCarriesPrincipalKey() {
        SpaceAclRecord record = new SpaceAclRecord();
        record.setId(9L);
        record.setSpaceId(SPACE);
        record.setPrincipalType(PrincipalType.DEPT.code());
        record.setPrincipalId(DEPT_RESEARCH);
        record.setPermission("view");
        record.setPrincipalKey("3:2");
        record.setReviewDueAt(OffsetDateTime.ofInstant(NOW.plusSeconds(365L * 24 * 60 * 60), ZoneOffset.UTC));
        record.setRevision(1L);
        record.setActive(true);
        record.setReviewStatus("PENDING");
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        when(mapper.listAcl(SPACE, 30)).thenReturn(List.of(record));

        var listed = service.list(SPACE);
        assertThat(listed).hasSize(1);
        assertThat(listed.get(0).principalKey()).isEqualTo("3:2");
        assertThat(listed.get(0).principalType()).isEqualTo(PrincipalType.DEPT);
    }

    @Test
    void invalidBatchShapeIsRejectedBeforeAuthorizationOrWrites() {
        var principal = new SpaceAclPrincipal(PrincipalType.USER, 2L);
        assertInvalidBatch(null, List.of("view"), "50");
        assertInvalidBatch(List.of(), List.of("view"), "50");
        assertInvalidBatch(LongStream.rangeClosed(1, 51)
                .mapToObj(id -> new SpaceAclPrincipal(PrincipalType.USER, id)).toList(), List.of("view"), "50");
        assertInvalidBatch(List.of(principal, principal), List.of("view"), "重复");
        assertInvalidBatch(Arrays.asList(principal, null), List.of("view"), "主体");
        assertInvalidBatch(List.of(new SpaceAclPrincipal(null, 2)), List.of("view"), "主体类型");
        assertInvalidBatch(List.of(new SpaceAclPrincipal(PrincipalType.USER, 0)), List.of("view"), "正整数");
        assertInvalidBatch(List.of(principal), null, "6");
        assertInvalidBatch(List.of(principal), List.of(), "6");
        assertInvalidBatch(List.of(principal), List.of("view", "download", "edit", "review", "comment", "manage", "share"), "6");
        assertInvalidBatch(List.of(principal), List.of("view", "view"), "重复");
        assertInvalidBatch(List.of(principal), List.of("view", " view "), "重复");
        assertInvalidBatch(List.of(principal), Arrays.asList("view", null), "不能为空");
        assertInvalidBatch(List.of(principal), List.of("view", " "), "不能为空");
        for (String unsupported : List.of("share", "approve", "Comment")) {
            assertInvalidBatch(List.of(principal), List.of("view", unsupported), "不被支持");
        }
        verifyNoInteractions(mapper, authorizer, audit);
    }

    private void assertInvalidBatch(List<SpaceAclPrincipal> principals, List<String> permissions, String message) {
        assertThatThrownBy(() -> service.grantBatch(SPACE, principals, permissions, "batch"))
                .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(400))
                .hasMessageContaining(message);
        verify(mapper, never()).grantAclVersioned(anyLong(), anyShort(), anyLong(), anyString(),
                ArgumentMatchers.any(), ArgumentMatchers.anyInt());
    }

    @Test
    void batchWithManageIsRejectedBeforeRoleLookupAndAnyWrite() {
        when(authorizer.requireGrantManage()).thenThrow(IdentityException.forbidden("缺少 space:grant-manage"));
        assertThatThrownBy(() -> service.grantBatch(SPACE,
                List.of(new SpaceAclPrincipal(PrincipalType.USER, 2), new SpaceAclPrincipal(PrincipalType.ROLE, 99)),
                List.of("view", "manage"), "batch"))
                .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(403));
        verify(authorizer).requireGrantManage();
        verify(authorizer, never()).requireSpaceManager(anyLong());
        verify(authorizer, never()).requireRoleReference(anyLong());
        verifyNoInteractions(mapper, audit);
    }

    @Test
    void batchWithoutManageUsesSpaceQualificationAndValidatesEveryRoleBeforeWriting() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        when(mapper.grantAclVersioned(anyLong(), anyShort(), anyLong(), anyString(),
                ArgumentMatchers.nullable(OffsetDateTime.class), ArgumentMatchers.anyInt())).thenReturn(1);
        var result = service.grantBatch(SPACE,
                List.of(new SpaceAclPrincipal(PrincipalType.ROLE, 2), new SpaceAclPrincipal(PrincipalType.ROLE, 3)),
                List.of("view", "download"), "batch");
        assertThat(result.grantedCount()).isEqualTo(4);
        var order = inOrder(authorizer, mapper, audit);
        order.verify(authorizer).requireSpaceManager(SPACE);
        order.verify(mapper).lockBatchRequest("SPACE_ACL_BATCH_GRANT:batch");
        order.verify(audit).existing(AuditScope.SPACE_ACL_BATCH_GRANT, "batch");
        order.verify(mapper).databaseTime();
        order.verify(authorizer).requireRoleReference(2);
        order.verify(authorizer).requireRoleReference(3);
        verify(mapper).grantAclVersioned(eq(SPACE), eq(PrincipalType.ROLE.code()), eq(2L), eq("view"),
                ArgumentMatchers.isNull(), eq(365));
        verify(authorizer, never()).requireGrantManage();
    }

    @Test
    void missingRoleRejectsWholeBatchBeforeEarlierValidPrincipalIsWritten() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        doThrow(IdentityException.badRequest("角色不存在")).when(authorizer).requireRoleReference(99);
        assertThatThrownBy(() -> service.grantBatch(SPACE,
                List.of(new SpaceAclPrincipal(PrincipalType.USER, 2), new SpaceAclPrincipal(PrincipalType.ROLE, 99)),
                List.of("view", "download"), "batch"))
                .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(400));
        var order = inOrder(authorizer);
        order.verify(authorizer).requireSpaceManager(SPACE);
        order.verify(authorizer).requireRoleReference(99);
        verify(mapper).lockBatchRequest("SPACE_ACL_BATCH_GRANT:batch");
        verify(mapper).databaseTime();
        verifyNoMoreInteractions(mapper);
        verify(audit).existing(AuditScope.SPACE_ACL_BATCH_GRANT, "batch");
        verifyNoMoreInteractions(audit);
    }

    @Test
    void disabledUserOrPrimaryDepartmentRejectsBothBatchQualificationPaths() {
        var identity = mock(IdentityService.class);
        var identityAuthorizer = mock(IdentityManagementAuthorizer.class);
        when(identityAuthorizer.requireLogin()).thenReturn(ADMIN);
        var realAuthorizer = new SpaceAuthorizer(identityAuthorizer, identity,
                new PermissionService(mock(PermissionMapper.class), identity));
        var subject = new SpaceAclService(mapper, realAuthorizer, audit);
        for (String reason : List.of("用户已停用", "用户主部门已停用")) {
            doThrow(IdentityException.disabled(reason)).when(identity).resolvePrincipal(ADMIN);
            for (var permissions : List.of(List.of("view", "download"), List.of("view", "manage"))) {
                assertThatThrownBy(() -> subject.grantBatch(SPACE,
                        List.of(new SpaceAclPrincipal(PrincipalType.USER, 2)), permissions, "batch"))
                        .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(403))
                        .hasMessage(reason);
                assertThatThrownBy(() -> subject.revokeBatch(SPACE, permissions.stream()
                        .map(permission -> new SpaceAclBatchRevokeItem(PrincipalType.USER, 2, permission)).toList(), "batch"))
                        .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(403))
                        .hasMessage(reason);
            }
        }
        verifyNoInteractions(mapper, audit);
    }

    @Test
    void batchReceiptAndAuditCountNewAndExistingEntriesAndBlockedPrincipals() throws Exception {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        when(mapper.grantAclVersioned(anyLong(), anyShort(), anyLong(), anyString(),
                ArgumentMatchers.nullable(OffsetDateTime.class), ArgumentMatchers.anyInt())).thenAnswer(call -> {
            short type = call.getArgument(1);
            long principalId = call.getArgument(2);
            String permission = call.getArgument(3);
            return type == PrincipalType.DEPT.code() && principalId == 2L && permission.equals("view")
                    || type == PrincipalType.USER.code() && principalId == 4L ? 0 : 1;
        });
        when(mapper.userIdsForPrincipal(PrincipalType.DEPT.code(), 2)).thenReturn(List.of(20L));
        when(mapper.userIdsForPrincipal(PrincipalType.DEPT.code(), 3)).thenReturn(List.of(30L));
        when(mapper.findUserClearance(20)).thenReturn((short) 1);
        when(mapper.findUserClearance(30)).thenReturn((short) 1);
        when(mapper.countDocumentsAboveClearance(SPACE, (short) 1)).thenReturn(2L);
        var result = service.grantBatch(SPACE, List.of(new SpaceAclPrincipal(PrincipalType.DEPT, 2),
                        new SpaceAclPrincipal(PrincipalType.DEPT, 3), new SpaceAclPrincipal(PrincipalType.USER, 4)),
                List.of("view", "download"), "batch");
        assertThat(result.spaceId()).isEqualTo(SPACE);
        assertThat(result.replayed()).isFalse();
        assertThat(result.items()).containsExactly(
                item(PrincipalType.DEPT, 2, "view", true),
                item(PrincipalType.DEPT, 2, "download", false),
                item(PrincipalType.DEPT, 3, "view", false),
                item(PrincipalType.DEPT, 3, "download", false),
                item(PrincipalType.USER, 4, "view", true),
                item(PrincipalType.USER, 4, "download", true));
        assertThat(result.grantedCount()).isEqualTo(3);
        assertThat(result.alreadyGrantedCount()).isEqualTo(3);
        assertThat(result.clearanceBlockedPrincipalCount()).isEqualTo(2);
        verify(mapper, times(6)).grantAclVersioned(anyLong(), anyShort(), anyLong(), anyString(),
                ArgumentMatchers.isNull(), eq(365));
        verify(mapper, times(6)).findAcl(anyLong(), anyShort(), anyLong(), anyString(), eq(30));
        verify(mapper, times(3)).appendAuthorizationReviewEvent(anyLong(), anyLong(), eq(ADMIN), anyString(),
                eq("batch"), eq("GRANTED"), ArgumentMatchers.isNull(), ArgumentMatchers.isNull(),
                ArgumentMatchers.isNull(), ArgumentMatchers.any(OffsetDateTime.class));
        verify(mapper).userIdsForPrincipal(PrincipalType.DEPT.code(), 2);
        verify(mapper).userIdsForPrincipal(PrincipalType.DEPT.code(), 3);
        verify(mapper, never()).userIdsForPrincipal(PrincipalType.USER.code(), 4);
        var after = ArgumentCaptor.forClass(String.class);
        verify(audit).appendSuccess(eq(AuditScope.SPACE_ACL_BATCH_GRANT), eq("batch"), eq(ADMIN), eq(SPACE),
                eq("batch-grant"), ArgumentMatchers.anyString(), after.capture());
        var json = new ObjectMapper().findAndRegisterModules();
        var snapshot = json.readTree(after.getValue());
        assertThat(snapshot.size()).isEqualTo(8);
        assertThat(snapshot.get("items")).isEqualTo(json.readTree(json.writeValueAsString(result.items())));
        assertThat(snapshot.get("spaceId").longValue()).isEqualTo(SPACE);
        assertThat(snapshot.get("grantedCount").longValue()).isEqualTo(3);
        assertThat(snapshot.get("alreadyGrantedCount").longValue()).isEqualTo(3);
        assertThat(snapshot.get("clearanceBlockedPrincipalCount").longValue()).isEqualTo(2);
        verify(authorizer, never()).requireRoleReference(anyLong());
    }

    @Test
    void batchAtMaximumSizeAcceptsAllSixBitsAndOnlyReadsClearance() {
        when(authorizer.requireGrantManage()).thenReturn(ADMIN);
        when(mapper.grantAclVersioned(anyLong(), anyShort(), anyLong(), anyString(),
                ArgumentMatchers.nullable(OffsetDateTime.class), ArgumentMatchers.anyInt())).thenReturn(1);
        when(mapper.userIdsForPrincipal(anyShort(), anyLong())).thenReturn(List.of(77L));
        when(mapper.findUserClearance(77)).thenReturn((short) 2);
        var principals = LongStream.rangeClosed(1, 50)
                .mapToObj(id -> new SpaceAclPrincipal(PrincipalType.USER, id)).toList();
        var result = service.grantBatch(SPACE, principals,
                List.of("view", "download", "edit", "review", "comment", "manage"), "max-batch");
        assertThat(result.items()).hasSize(300);
        assertThat(result.grantedCount()).isEqualTo(300);
        verify(authorizer).requireGrantManage();
        verify(authorizer, never()).requireSpaceManager(anyLong());
        verify(mapper, times(300)).grantAclVersioned(anyLong(), anyShort(), anyLong(), anyString(),
                ArgumentMatchers.isNull(), eq(365));
        verify(mapper, times(300)).findAcl(anyLong(), anyShort(), anyLong(), anyString(), eq(30));
        verify(mapper, times(300)).appendAuthorizationReviewEvent(anyLong(), anyLong(), eq(ADMIN), anyString(),
                eq("max-batch"), eq("GRANTED"), ArgumentMatchers.isNull(), ArgumentMatchers.isNull(),
                ArgumentMatchers.isNull(), ArgumentMatchers.any(OffsetDateTime.class));
        verify(mapper, times(50)).userIdsForPrincipal(anyShort(), anyLong());
        verify(mapper, times(50)).findUserClearance(77);
        verify(mapper, times(50)).countDocumentsAboveClearance(SPACE, (short) 2);
        verify(mapper).lockBatchRequest("SPACE_ACL_BATCH_GRANT:max-batch");
        verify(mapper).databaseTime();
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void batchWriteFailureRollsBackTheSharedRowEventAndAuditTransaction() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        when(mapper.grantAclVersioned(eq(SPACE), eq(PrincipalType.USER.code()), eq(8L), anyString(),
                ArgumentMatchers.isNull(), eq(365)))
                .thenReturn(1)
                .thenThrow(new IllegalStateException("test-write-failure"));
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        TransactionStatus transaction = new SimpleTransactionStatus();
        when(transactionManager.getTransaction(ArgumentMatchers.any())).thenReturn(transaction);
        var proxyFactory = new ProxyFactory(service);
        proxyFactory.addAdvice(new TransactionInterceptor(transactionManager,
                new AnnotationTransactionAttributeSource()));
        var transactionalService = (SpaceAclService) proxyFactory.getProxy();

        assertThatThrownBy(() -> transactionalService.grantBatch(SPACE,
                List.of(new SpaceAclPrincipal(PrincipalType.USER, 8)), List.of("view", "download"), "rollback-batch"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("test-write-failure");

        verify(mapper).grantAclVersioned(SPACE, PrincipalType.USER.code(), 8, "view", null, 365);
        verify(mapper).appendAuthorizationReviewEvent(anyLong(), anyLong(), eq(ADMIN),
                eq(AuditScope.SPACE_ACL_BATCH_GRANT.name()), eq("rollback-batch"), eq("GRANTED"),
                ArgumentMatchers.isNull(), ArgumentMatchers.isNull(), ArgumentMatchers.isNull(),
                ArgumentMatchers.any(OffsetDateTime.class));
        verify(audit, never()).appendSuccess(eq(AuditScope.SPACE_ACL_BATCH_GRANT), anyString(), anyLong(),
                anyLong(), anyString(), anyString(), anyString());
        verify(transactionManager).rollback(transaction);
        verify(transactionManager, never()).commit(ArgumentMatchers.any());
    }

    @Test
    void batchReplayRejectsOtherOrMissingActorAndSpaceBeforeReadingSnapshot() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        Long[][] bindings = {
                {ADMIN + 1, SPACE}, {ADMIN, SPACE + 1}, {ADMIN + 1, SPACE + 1},
                {null, SPACE}, {ADMIN, null}
        };
        for (Long[] binding : bindings) {
            when(audit.existing(AuditScope.SPACE_ACL_BATCH_GRANT, "bound-batch")).thenReturn(
                    new IdentityAuditRecord(1L, UUID.randomUUID(), "SPACE_ACL_BATCH_GRANT", "bound-batch",
                            binding[0], "space-acl", binding[1], "batch-grant", "SUCCESS", "{}",
                            "unreadable snapshot", null, Instant.EPOCH));
            assertThatThrownBy(() -> service.grantBatch(SPACE,
                    List.of(new SpaceAclPrincipal(PrincipalType.ROLE, 99)), List.of("view"), "bound-batch"))
                    .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(409))
                    .hasMessage("请求标识已用于不同操作");
        }
        verify(authorizer, times(bindings.length)).requireSpaceManager(SPACE);
        verifyNoMoreInteractions(authorizer);
        verify(audit, times(bindings.length)).existing(AuditScope.SPACE_ACL_BATCH_GRANT, "bound-batch");
        verifyNoMoreInteractions(audit);
        verify(mapper, times(bindings.length)).lockBatchRequest("SPACE_ACL_BATCH_GRANT:bound-batch");
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void batchReplayRejectsSnapshotForAnotherSpaceEvenWhenAuditBindingMatches() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        String snapshot = """
                {"spaceId":2,"items":[{"principalType":"USER","principalId":999,"permission":"manage","alreadyGranted":false}],
                 "grantedCount":1,"alreadyGrantedCount":0,"clearanceBlockedPrincipalCount":0}
                """;
        when(audit.existing(AuditScope.SPACE_ACL_BATCH_GRANT, "bound-batch")).thenReturn(
                new IdentityAuditRecord(1L, UUID.randomUUID(), "SPACE_ACL_BATCH_GRANT", "bound-batch",
                        ADMIN, "space-acl", SPACE, "batch-grant", "SUCCESS", "{}", snapshot, null, Instant.EPOCH));
        assertThatThrownBy(() -> service.grantBatch(SPACE,
                List.of(new SpaceAclPrincipal(PrincipalType.USER, 2)), List.of("view"), "bound-batch"))
                .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(409))
                .hasMessage("请求标识已用于不同操作");
        verify(audit).existing(AuditScope.SPACE_ACL_BATCH_GRANT, "bound-batch");
        verifyNoMoreInteractions(audit);
        verify(mapper).lockBatchRequest("SPACE_ACL_BATCH_GRANT:bound-batch");
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void replayRebuildsFirstReceiptWithoutReadingOrWritingAclOrClearance() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        when(mapper.grantAclVersioned(anyLong(), anyShort(), anyLong(), anyString(),
                ArgumentMatchers.nullable(OffsetDateTime.class), ArgumentMatchers.anyInt())).thenReturn(1);
        when(mapper.userIdsForPrincipal(PrincipalType.USER.code(), Long.MAX_VALUE)).thenReturn(List.of(2L));
        when(mapper.findUserClearance(2)).thenReturn((short) 1);
        when(mapper.countDocumentsAboveClearance(SPACE, (short) 1)).thenReturn(2L);
        var principals = List.of(new SpaceAclPrincipal(PrincipalType.USER, Long.MAX_VALUE));
        var permissions = List.of("view", "download");
        var first = service.grantBatch(SPACE, principals, permissions, "replay-batch");
        var before = ArgumentCaptor.forClass(String.class);
        var after = ArgumentCaptor.forClass(String.class);
        verify(audit).appendSuccess(eq(AuditScope.SPACE_ACL_BATCH_GRANT), eq("replay-batch"), eq(ADMIN), eq(SPACE),
                eq("batch-grant"), before.capture(), after.capture());
        when(audit.existing(AuditScope.SPACE_ACL_BATCH_GRANT, "replay-batch")).thenReturn(new IdentityAuditRecord(
                1L, UUID.randomUUID(), "SPACE_ACL_BATCH_GRANT", "replay-batch", ADMIN, "space-acl", SPACE,
                "batch-grant", "SUCCESS", before.getValue(), after.getValue(), null, Instant.EPOCH));
        clearInvocations(mapper, audit);
        var replay = service.grantBatch(SPACE, principals, permissions, "replay-batch");
        assertThat(replay).isEqualTo(new SpaceAclBatchGrantResult(first.spaceId(), first.items(), first.grantedCount(),
                first.alreadyGrantedCount(), first.clearanceBlockedPrincipalCount(), true));
        verify(mapper).lockBatchRequest("SPACE_ACL_BATCH_GRANT:replay-batch");
        verifyNoMoreInteractions(mapper);
        verify(audit).existing(AuditScope.SPACE_ACL_BATCH_GRANT, "replay-batch");
        verifyNoMoreInteractions(audit);
    }

    @Test
    void batchGrantUsesOneNormalizedRequestIdForLockAuditAndReplay() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        when(mapper.grantAclVersioned(anyLong(), anyShort(), anyLong(), anyString(),
                ArgumentMatchers.nullable(OffsetDateTime.class), ArgumentMatchers.anyInt())).thenReturn(1);
        var principals = List.of(new SpaceAclPrincipal(PrincipalType.USER, 2));
        var first = service.grantBatch(SPACE, principals, List.of("view"), " \tnormalized-grant \r\n");
        var before = ArgumentCaptor.forClass(String.class);
        var after = ArgumentCaptor.forClass(String.class);
        var order = inOrder(mapper, audit);
        order.verify(mapper).lockBatchRequest("SPACE_ACL_BATCH_GRANT:normalized-grant");
        order.verify(audit).existing(AuditScope.SPACE_ACL_BATCH_GRANT, "normalized-grant");
        order.verify(audit).appendSuccess(eq(AuditScope.SPACE_ACL_BATCH_GRANT), eq("normalized-grant"), eq(ADMIN), eq(SPACE),
                eq("batch-grant"), before.capture(), after.capture());
        when(audit.existing(AuditScope.SPACE_ACL_BATCH_GRANT, "normalized-grant")).thenReturn(new IdentityAuditRecord(
                1L, UUID.randomUUID(), "SPACE_ACL_BATCH_GRANT", "normalized-grant", ADMIN, "space-acl", SPACE,
                "batch-grant", "SUCCESS", before.getValue(), after.getValue(), null, Instant.EPOCH));
        clearInvocations(mapper, audit);
        for (String requestId : List.of("normalized-grant", " normalized-grant ", "\tnormalized-grant\r\n")) {
            var replay = service.grantBatch(SPACE, principals, List.of("view"), requestId);
            assertThat(replay).isEqualTo(new SpaceAclBatchGrantResult(SPACE, first.items(), first.grantedCount(),
                    first.alreadyGrantedCount(), first.clearanceBlockedPrincipalCount(), true));
        }
        assertThatThrownBy(() -> service.grantBatch(SPACE, principals, List.of("download"), " normalized-grant "))
                .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(409));
        verify(mapper, times(4)).lockBatchRequest("SPACE_ACL_BATCH_GRANT:normalized-grant");
        verify(audit, times(4)).existing(AuditScope.SPACE_ACL_BATCH_GRANT, "normalized-grant");
        verifyNoMoreInteractions(mapper, audit);
    }

    @Test
    void replayWithOmittedReviewCycleKeepsTheOriginalResolvedDefaultAfterConfigurationChange() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        var principals = List.of(new SpaceAclPrincipal(PrincipalType.USER, 8));
        var first = service.grantBatch(SPACE, principals, List.of("view"), null, null, "default-cycle-replay");
        var before = ArgumentCaptor.forClass(String.class);
        var after = ArgumentCaptor.forClass(String.class);
        verify(audit).appendSuccess(eq(AuditScope.SPACE_ACL_BATCH_GRANT), eq("default-cycle-replay"),
                eq(ADMIN), eq(SPACE), eq("batch-grant"), before.capture(), after.capture());
        when(audit.existing(AuditScope.SPACE_ACL_BATCH_GRANT, "default-cycle-replay")).thenReturn(
                new IdentityAuditRecord(1L, UUID.randomUUID(), "SPACE_ACL_BATCH_GRANT", "default-cycle-replay",
                        ADMIN, "space-acl", SPACE, "batch-grant", "SUCCESS", before.getValue(), after.getValue(),
                        null, Instant.EPOCH));
        var updatedDefault = new SpaceAclService(mapper, authorizer, audit,
                new AuthorizationReviewProperties(365, 180, 30));
        clearInvocations(mapper, audit);

        var replay = updatedDefault.grantBatch(SPACE, principals, List.of("view"), null, null,
                "default-cycle-replay");

        assertThat(first.reviewCycleDays()).isEqualTo(365);
        assertThat(replay.reviewCycleDays()).isEqualTo(365);
        assertThat(replay.replayed()).isTrue();
        verify(mapper).lockBatchRequest("SPACE_ACL_BATCH_GRANT:default-cycle-replay");
        verify(audit).existing(AuditScope.SPACE_ACL_BATCH_GRANT, "default-cycle-replay");
        verifyNoMoreInteractions(mapper, audit);
    }

    @Test
    void batchRevokeUsesOneNormalizedRequestIdForLockAuditAndReplay() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        when(mapper.revokeAcl(SPACE, PrincipalType.USER.code(), 2, "view")).thenReturn(1);
        var items = List.of(new SpaceAclBatchRevokeItem(PrincipalType.USER, 2, "view"));
        var first = service.revokeBatch(SPACE, items, " \tnormalized-revoke \r\n");
        var after = ArgumentCaptor.forClass(String.class);
        var order = inOrder(mapper, audit);
        order.verify(mapper).lockBatchRequest("SPACE_ACL_BATCH_REVOKE:normalized-revoke");
        order.verify(audit).existing(AuditScope.SPACE_ACL_BATCH_REVOKE, "normalized-revoke");
        order.verify(audit).appendSuccess(eq(AuditScope.SPACE_ACL_BATCH_REVOKE), eq("normalized-revoke"), eq(ADMIN), eq(SPACE),
                eq("batch-revoke"), eq("{}"), after.capture());
        when(audit.existing(AuditScope.SPACE_ACL_BATCH_REVOKE, "normalized-revoke")).thenReturn(
                revokeSnapshot("normalized-revoke", ADMIN, SPACE, after.getValue()));
        clearInvocations(mapper, audit);
        for (String requestId : List.of("normalized-revoke", " normalized-revoke ", "\tnormalized-revoke\r\n")) {
            var replay = service.revokeBatch(SPACE, items, requestId);
            assertThat(replay).isEqualTo(new SpaceAclBatchRevokeResult(SPACE, first.items(), first.removedCount(),
                    first.absentCount(), true));
        }
        assertThatThrownBy(() -> service.revokeBatch(SPACE,
                List.of(new SpaceAclBatchRevokeItem(PrincipalType.USER, 2, "download")), " normalized-revoke "))
                .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(409));
        verify(mapper, times(4)).lockBatchRequest("SPACE_ACL_BATCH_REVOKE:normalized-revoke");
        verify(audit, times(4)).existing(AuditScope.SPACE_ACL_BATCH_REVOKE, "normalized-revoke");
        verifyNoMoreInteractions(mapper, audit);
    }

    @Test
    void batchRejectsIdsThatNormalizeToBlankBeforeAuthorization() {
        var principals = List.of(new SpaceAclPrincipal(PrincipalType.USER, 2));
        var items = List.of(new SpaceAclBatchRevokeItem(PrincipalType.USER, 2, "view"));
        for (String requestId : Arrays.asList(null, "", " ", "\t\r\n", "\u2003", "\0", " \0 ")) {
            assertThatThrownBy(() -> service.grantBatch(SPACE, principals, List.of("view"), requestId))
                    .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(400));
            assertThatThrownBy(() -> service.revokeBatch(SPACE, items, requestId))
                    .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(400));
        }
        verifyNoInteractions(authorizer, mapper, audit);
    }

    @Test
    void invalidRevokeBatchIsRejectedBeforeQualificationLocksAndWrites() {
        var item = new SpaceAclBatchRevokeItem(PrincipalType.USER, 2, "view");
        assertInvalidRevokeBatch(null);
        assertInvalidRevokeBatch(List.of());
        assertInvalidRevokeBatch(LongStream.rangeClosed(1, 301)
                .mapToObj(id -> new SpaceAclBatchRevokeItem(PrincipalType.USER, id, "view")).toList());
        assertInvalidRevokeBatch(List.of(item, item));
        assertInvalidRevokeBatch(List.of(item, new SpaceAclBatchRevokeItem(PrincipalType.USER, 2, " view ")));
        assertInvalidRevokeBatch(Arrays.asList(item, null));
        assertInvalidRevokeBatch(List.of(item, new SpaceAclBatchRevokeItem(null, 3, "view")));
        for (long id : List.of(0L, -1L)) {
            assertInvalidRevokeBatch(List.of(item, new SpaceAclBatchRevokeItem(PrincipalType.DEPT, id, "view")));
        }
        for (String permission : Arrays.asList(null, "", " ", "share", "View")) {
            assertInvalidRevokeBatch(List.of(item, new SpaceAclBatchRevokeItem(PrincipalType.DEPT, 3, permission)));
        }
        for (long spaceId : List.of(0L, -1L)) {
            assertThatThrownBy(() -> service.revokeBatch(spaceId, List.of(item), "batch"))
                    .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(400));
        }
        for (String requestId : Arrays.asList(null, "", " ")) {
            assertThatThrownBy(() -> service.revokeBatch(SPACE, List.of(item), requestId))
                    .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(400));
        }
        verifyNoInteractions(mapper, authorizer, audit);
    }

    private void assertInvalidRevokeBatch(List<SpaceAclBatchRevokeItem> items) {
        assertThatThrownBy(() -> service.revokeBatch(SPACE, items, "batch"))
                .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(400))
                .hasMessageContaining("300");
    }

    @Test
    void revokeBatchContainingManageRejectsSpaceManagerBeforeAnyLockOrWrite() {
        when(authorizer.requireGrantManage()).thenThrow(IdentityException.forbidden("缺少 space:grant-manage"));
        assertThatThrownBy(() -> service.revokeBatch(SPACE, List.of(
                new SpaceAclBatchRevokeItem(PrincipalType.USER, 2, "view"),
                new SpaceAclBatchRevokeItem(PrincipalType.USER, 2, "manage")), "batch"))
                .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(403));
        verify(authorizer).requireGrantManage();
        verifyNoMoreInteractions(authorizer);
        verifyNoInteractions(mapper, audit);
    }

    @Test
    void revokeBatchOnlyRemovesExplicitEntriesIncludingDeletedRolesAndAuditsCounts() throws Exception {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        when(mapper.revokeAcl(SPACE, PrincipalType.DEPT.code(), 2, "view")).thenReturn(1);
        when(mapper.revokeAcl(SPACE, PrincipalType.ROLE.code(), 99, "comment")).thenReturn(1);
        var items = List.of(new SpaceAclBatchRevokeItem(PrincipalType.DEPT, 2, " view "),
                new SpaceAclBatchRevokeItem(PrincipalType.DEPT, 3, "download"),
                new SpaceAclBatchRevokeItem(PrincipalType.ROLE, 99, "comment"));
        var result = service.revokeBatch(SPACE, items, "revoke-batch");
        assertThat(result).isEqualTo(new SpaceAclBatchRevokeResult(SPACE, List.of(
                new SpaceAclBatchRevokeResult.Item(PrincipalType.DEPT, 2, "view", true),
                new SpaceAclBatchRevokeResult.Item(PrincipalType.DEPT, 3, "download", false),
                new SpaceAclBatchRevokeResult.Item(PrincipalType.ROLE, 99, "comment", true)), 2, 1, false));
        var order = inOrder(authorizer, mapper, audit);
        order.verify(authorizer).requireSpaceManager(SPACE);
        order.verify(mapper).lockBatchRequest("SPACE_ACL_BATCH_REVOKE:revoke-batch");
        order.verify(audit).existing(AuditScope.SPACE_ACL_BATCH_REVOKE, "revoke-batch");
        order.verify(mapper).lockAcl(SPACE, PrincipalType.ROLE.code(), 99L, "comment", 30);
        order.verify(mapper).lockAcl(SPACE, PrincipalType.DEPT.code(), 2L, "view", 30);
        order.verify(mapper).lockAcl(SPACE, PrincipalType.DEPT.code(), 3L, "download", 30);
        order.verify(mapper).revokeAcl(SPACE, PrincipalType.ROLE.code(), 99, "comment");
        order.verify(mapper).appendAuthorizationReviewEvent(anyLong(), eq(1L), eq(ADMIN),
                eq(AuditScope.SPACE_ACL_BATCH_REVOKE.name()), eq("revoke-batch"), eq("REVOKED"),
                ArgumentMatchers.isNull(), ArgumentMatchers.isNull(), any(OffsetDateTime.class),
                ArgumentMatchers.isNull());
        order.verify(mapper).revokeAcl(SPACE, PrincipalType.DEPT.code(), 2, "view");
        order.verify(mapper).appendAuthorizationReviewEvent(anyLong(), eq(1L), eq(ADMIN),
                eq(AuditScope.SPACE_ACL_BATCH_REVOKE.name()), eq("revoke-batch"), eq("REVOKED"),
                ArgumentMatchers.isNull(), ArgumentMatchers.isNull(), any(OffsetDateTime.class),
                ArgumentMatchers.isNull());
        order.verify(mapper).revokeAcl(SPACE, PrincipalType.DEPT.code(), 3, "download");
        var after = ArgumentCaptor.forClass(String.class);
        order.verify(audit).appendSuccess(eq(AuditScope.SPACE_ACL_BATCH_REVOKE), eq("revoke-batch"), eq(ADMIN), eq(SPACE),
                eq("batch-revoke"), eq("{}"), after.capture());
        verifyNoMoreInteractions(mapper, authorizer, audit);
        var json = new ObjectMapper();
        var snapshot = json.readTree(after.getValue());
        assertThat(snapshot.size()).isEqualTo(5);
        assertThat(snapshot.get("spaceId").longValue()).isEqualTo(SPACE);
        assertThat(snapshot.get("removedCount").longValue()).isEqualTo(2);
        assertThat(snapshot.get("absentCount").longValue()).isEqualTo(1);
        assertThat(snapshot.get("items")).isEqualTo(json.readTree(json.writeValueAsString(result.items())));
        assertThat(snapshot.get("reviewGrants")).hasSize(2);
    }

    @Test
    void revokeBatchAllowsRemovingAllManageAndAcceptsThreeHundredEntries() {
        when(authorizer.requireGrantManage()).thenReturn(ADMIN);
        when(mapper.revokeAcl(anyLong(), anyShort(), anyLong(), anyString())).thenReturn(1);
        var items = LongStream.rangeClosed(1, 300)
                .mapToObj(id -> new SpaceAclBatchRevokeItem(PrincipalType.USER, id, "manage")).toList();
        var result = service.revokeBatch(SPACE, items, "max-revoke");
        assertThat(result.removedCount()).isEqualTo(300);
        assertThat(result.absentCount()).isZero();
        verify(authorizer).requireGrantManage();
        verifyNoMoreInteractions(authorizer);
        verify(mapper).lockBatchRequest("SPACE_ACL_BATCH_REVOKE:max-revoke");
        verify(mapper, times(300)).lockAcl(eq(SPACE), eq(PrincipalType.USER.code()), anyLong(), eq("manage"), eq(30));
        verify(mapper, times(300)).revokeAcl(eq(SPACE), eq(PrincipalType.USER.code()), anyLong(), eq("manage"));
        verify(mapper, times(300)).appendAuthorizationReviewEvent(anyLong(), eq(1L), eq(ADMIN),
                eq(AuditScope.SPACE_ACL_BATCH_REVOKE.name()), eq("max-revoke"), eq("REVOKED"),
                ArgumentMatchers.isNull(), ArgumentMatchers.isNull(), any(OffsetDateTime.class),
                ArgumentMatchers.isNull());
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void revokeReplayKeepsFirstReceiptDespiteReorderedItemsOrRegrantedAcl() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        when(mapper.revokeAcl(SPACE, PrincipalType.USER.code(), Long.MAX_VALUE, "view")).thenReturn(1);
        var items = List.of(new SpaceAclBatchRevokeItem(PrincipalType.USER, Long.MAX_VALUE, "view"),
                new SpaceAclBatchRevokeItem(PrincipalType.DEPT, 3, "download"));
        var first = service.revokeBatch(SPACE, items, "replay-revoke");
        var after = ArgumentCaptor.forClass(String.class);
        verify(audit).appendSuccess(eq(AuditScope.SPACE_ACL_BATCH_REVOKE), eq("replay-revoke"), eq(ADMIN), eq(SPACE),
                eq("batch-revoke"), eq("{}"), after.capture());
        when(audit.existing(AuditScope.SPACE_ACL_BATCH_REVOKE, "replay-revoke")).thenReturn(
                revokeSnapshot("replay-revoke", ADMIN, SPACE, after.getValue()));
        // 即使其他操作已重新授予，重放也不得再次调用撤销。
        when(mapper.revokeAcl(anyLong(), anyShort(), anyLong(), anyString())).thenReturn(1);
        clearInvocations(mapper, audit);
        var replay = service.revokeBatch(SPACE, items.reversed(), "replay-revoke");
        assertThat(replay).isEqualTo(new SpaceAclBatchRevokeResult(SPACE, first.items(), 1, 1, true));
        verify(mapper).lockBatchRequest("SPACE_ACL_BATCH_REVOKE:replay-revoke");
        verify(audit).existing(AuditScope.SPACE_ACL_BATCH_REVOKE, "replay-revoke");
        verifyNoMoreInteractions(mapper, audit);
    }

    @Test
    void revokeReplayRejectsMissingBindingsMalformedSnapshotsAndDifferentEntryCombinations() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        var items = List.of(new SpaceAclBatchRevokeItem(PrincipalType.USER, 2, "view"),
                new SpaceAclBatchRevokeItem(PrincipalType.USER, 3, "download"));
        Long[][] bindings = {{ADMIN + 1, SPACE}, {ADMIN, SPACE + 1}, {null, SPACE}, {ADMIN, null}};
        for (Long[] binding : bindings) {
            when(audit.existing(AuditScope.SPACE_ACL_BATCH_REVOKE, "bad-revoke"))
                    .thenReturn(revokeSnapshot("bad-revoke", binding[0], binding[1], "{}"));
            assertRevokeReplayConflict(items);
        }
        var snapshots = Arrays.asList(null, "{", "null", "{\"spaceId\":1}", "{\"spaceId\":2,\"items\":[]}",
                "{\"spaceId\":1,\"items\":[null]}", """
                {"spaceId":1,"items":[
                 {"principalType":"USER","principalId":2,"permission":"download","removed":true},
                 {"principalType":"USER","principalId":3,"permission":"view","removed":true}],
                 "removedCount":2,"absentCount":0}
                """);
        for (String snapshot : snapshots) {
            when(audit.existing(AuditScope.SPACE_ACL_BATCH_REVOKE, "bad-revoke"))
                    .thenReturn(revokeSnapshot("bad-revoke", ADMIN, SPACE, snapshot));
            assertRevokeReplayConflict(items);
        }
        verify(mapper, times(bindings.length + snapshots.size())).lockBatchRequest("SPACE_ACL_BATCH_REVOKE:bad-revoke");
        verify(audit, times(bindings.length + snapshots.size())).existing(AuditScope.SPACE_ACL_BATCH_REVOKE, "bad-revoke");
        verifyNoMoreInteractions(mapper, audit);
    }

    private void assertRevokeReplayConflict(List<SpaceAclBatchRevokeItem> items) {
        assertThatThrownBy(() -> service.revokeBatch(SPACE, items, "bad-revoke"))
                .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(409))
                .hasMessage("请求标识已用于不同操作");
    }

    private static IdentityAuditRecord revokeSnapshot(String requestId, Long actor, Long space, String snapshot) {
        return new IdentityAuditRecord(1L, UUID.randomUUID(), "SPACE_ACL_BATCH_REVOKE", requestId, actor,
                "space-acl", space, "batch-revoke", "SUCCESS", "{}", snapshot, null, Instant.EPOCH);
    }

    private static SpaceAclRecord acl(long spaceId, short principalType, long principalId, String permission) {
        var record = new SpaceAclRecord();
        record.setId(Math.abs((long) Objects.hash(spaceId, principalType, principalId, permission)) + 1);
        record.setSpaceId(spaceId);
        record.setPrincipalType(principalType);
        record.setPrincipalId(principalId);
        record.setPermission(permission);
        record.setPrincipalKey(principalType + ":" + principalId);
        record.setPrincipalName("主体");
        record.setExpiresAt(null);
        record.setReviewDueAt(OffsetDateTime.ofInstant(NOW.plusSeconds(365L * 24 * 60 * 60), ZoneOffset.UTC));
        record.setLastReviewedAt(null);
        record.setRevision(1L);
        record.setActive(true);
        record.setReviewStatus("PENDING");
        return record;
    }

    private static SpaceAclBatchGrantResult.Item item(PrincipalType principalType, long principalId,
                                                       String permission, boolean alreadyGranted) {
        return new SpaceAclBatchGrantResult.Item(principalType, principalId, permission, alreadyGranted, 1,
                null, OffsetDateTime.ofInstant(NOW.plusSeconds(365L * 24 * 60 * 60), ZoneOffset.UTC));
    }

    @Test
    void batchSnapshotRequiresSameContentButIgnoresOrdering() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        var principals = List.of(new SpaceAclPrincipal(PrincipalType.USER, 2), new SpaceAclPrincipal(PrincipalType.DEPT, 3));
        var first = service.grantBatch(SPACE, principals, List.of("view", "download"), "bound-batch");
        var before = ArgumentCaptor.forClass(String.class);
        var after = ArgumentCaptor.forClass(String.class);
        verify(audit).appendSuccess(eq(AuditScope.SPACE_ACL_BATCH_GRANT), eq("bound-batch"), eq(ADMIN), eq(SPACE),
                eq("batch-grant"), before.capture(), after.capture());
        when(audit.existing(AuditScope.SPACE_ACL_BATCH_GRANT, "bound-batch")).thenReturn(new IdentityAuditRecord(
                1L, UUID.randomUUID(), "SPACE_ACL_BATCH_GRANT", "bound-batch", ADMIN, "space-acl", SPACE,
                "batch-grant", "SUCCESS", before.getValue(), after.getValue(), null, Instant.EPOCH));
        clearInvocations(mapper, audit);
        var replay = service.grantBatch(SPACE, principals.reversed(), List.of("download", "view"), "bound-batch");
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.items()).hasSize(4);
        assertThat(replay.grantedCount()).isEqualTo(first.grantedCount());
        assertThat(replay.clearanceBlockedPrincipalCount()).isEqualTo(first.clearanceBlockedPrincipalCount());
        assertThatThrownBy(() -> service.grantBatch(SPACE, principals, List.of("view"), "bound-batch"))
                .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(409));
        assertThatThrownBy(() -> service.grantBatch(SPACE,
                List.of(new SpaceAclPrincipal(PrincipalType.USER, 3)), List.of("download", "view"), "bound-batch"))
                .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(409));
        verify(mapper, times(3)).lockBatchRequest("SPACE_ACL_BATCH_GRANT:bound-batch");
        verify(audit, times(3)).existing(AuditScope.SPACE_ACL_BATCH_GRANT, "bound-batch");
        verifyNoMoreInteractions(mapper, audit);
    }

    @Test
    void unreadableOrIncompleteBatchSnapshotIsConflictWithoutAnyWrite() {
        when(authorizer.requireSpaceManager(SPACE)).thenReturn(ADMIN);
        var snapshots = Arrays.asList(null, "{", "null", "{}", "{\"spaceId\":1}",
                "{\"spaceId\":1,\"items\":[null]}", "{\"spaceId\":1,\"items\":[]}");
        for (String snapshot : snapshots) {
            when(audit.existing(AuditScope.SPACE_ACL_BATCH_GRANT, "bad-batch")).thenReturn(new IdentityAuditRecord(
                    1L, UUID.randomUUID(), "SPACE_ACL_BATCH_GRANT", "bad-batch", ADMIN, "space-acl", SPACE,
                    "batch-grant", "SUCCESS", "{}", snapshot, null, Instant.EPOCH));
            assertThatThrownBy(() -> service.grantBatch(SPACE,
                    List.of(new SpaceAclPrincipal(PrincipalType.USER, 2)), List.of("view"), "bad-batch"))
                    .isInstanceOfSatisfying(IdentityException.class, error -> assertThat(error.httpStatus()).isEqualTo(409))
                    .hasMessage("请求标识已用于不同操作");
        }
        verify(mapper, times(snapshots.size())).lockBatchRequest("SPACE_ACL_BATCH_GRANT:bad-batch");
        verify(audit, times(snapshots.size())).existing(AuditScope.SPACE_ACL_BATCH_GRANT, "bad-batch");
        verifyNoMoreInteractions(mapper, audit);
    }
}
