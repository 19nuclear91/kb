package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.auth.service.EpochSessionService;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.document.service.DocumentVersionAccessService;
import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.embedding.service.EmbeddingControlService;
import com.zhishiku.kb.app.mapper.health.HealthScanMapper;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.app.space.model.SpaceRecord;
import com.zhishiku.kb.app.space.service.SpaceQueryService;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.embedding.EmbeddingClientRegistry;
import com.zhishiku.kb.common.embedding.EmbeddingConnection;
import com.zhishiku.kb.common.embedding.EmbeddingControl;
import com.zhishiku.kb.common.embedding.EmbeddingProfile;
import com.zhishiku.kb.common.embedding.EmbeddingProfileDefinition;
import com.zhishiku.kb.common.embedding.EmbeddingRole;
import com.zhishiku.kb.common.embedding.ProfileEmbeddingClient;
import com.zhishiku.kb.common.security.PermissionScope;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HealthScanExecutionAccessTest {
    private static final long SPACE_ID = 9;
    private static final long ACTOR_ID = 7;
    private static final UUID SCAN_ID = UUID.fromString("73c03dd7-a6c6-4b85-953c-9ddb48a9b34b");
    private static final SourceKey SOURCE = new SourceKey(11, 21);
    private static final EmbeddingProfile PROFILE = new EmbeddingProfile("remote-v1", "remote", "source-v1",
            "model-v1", "revision-1", 1024, "cosine", "identity-v1", "identity-v1", "query", "document",
            "embeddings-v1");

    @Test
    void everyBatchRequiresCurrentIdentityPermissionsSpaceProfileAndExactFixedSources() {
        var fixture = fixture(true, List.of(SOURCE), List.of(SOURCE));

        fixture.access().requireCurrent(task());

        verify(fixture.sessions()).executionIdentityCurrent(ACTOR_ID, 3);
        verify(fixture.scans()).currentReadableSources(SCAN_ID, SPACE_ID, List.of(SPACE_ID), List.of("1:7"),
                (short) 3, PROFILE.profileId(), PROFILE.fingerprint(), 7);
        verify(fixture.versions()).visible(any(PermissionService.PrincipalHandle.class), eq(Set.of(SOURCE)), any());
    }

    @Test
    void revokedInitiatorPermissionOrMovedSourceCancelsWithoutContinuing() {
        var revokedIdentity = fixture(false, List.of(SOURCE), List.of(SOURCE));
        assertUnavailable(revokedIdentity);
        verify(revokedIdentity.scans(), never()).sources(SCAN_ID);

        var revokedPermission = fixture(true, false, List.of(SOURCE), List.of(SOURCE));
        assertUnavailable(revokedPermission);
        verify(revokedPermission.scans(), never()).sources(SCAN_ID);

        var movedSource = fixture(true, List.of(SOURCE), List.of());
        assertUnavailable(movedSource);
        verify(movedSource.versions(), never()).visible(any(), any(), any());

        var replacedVersion = fixture(true, List.of(SOURCE), List.of(new SourceKey(SOURCE.documentId(), 99)));
        assertUnavailable(replacedVersion);
        verify(replacedVersion.versions(), never()).visible(any(), any(), any());
    }

    @Test
    void rebuildProfileOrEpochChangeCancelsFixedTask() {
        var fixture = fixture(true, List.of(SOURCE), List.of(SOURCE));
        when(fixture.embedding().lockShared()).thenReturn(new EmbeddingControl("ACTIVE", PROFILE.profileId(),
                PROFILE.fingerprint(), null, null, 8, null));

        assertUnavailable(fixture);

        verify(fixture.scans(), never()).sources(SCAN_ID);

        var archived = fixture(true, List.of(SOURCE), List.of(SOURCE));
        var space = mock(SpaceRecord.class);
        when(space.getArchived()).thenReturn(true);
        when(archived.spaces().findManaged(any(PermissionService.PrincipalHandle.class), eq(SPACE_ID)))
                .thenReturn(space);
        assertUnavailable(archived);
        verify(archived.scans(), never()).sources(SCAN_ID);
    }

    private static void assertUnavailable(Fixture fixture) {
        assertThatThrownBy(() -> fixture.access().requireCurrent(task())).isInstanceOf(HealthFailure.class)
                .extracting(error -> ((HealthFailure) error).status()).isEqualTo(503);
    }

    private static Fixture fixture(boolean identityCurrent, List<SourceKey> frozen, List<SourceKey> current) {
        return fixture(identityCurrent, true, frozen, current);
    }

    private static Fixture fixture(boolean identityCurrent, boolean scanPermission, List<SourceKey> frozen,
                                   List<SourceKey> current) {
        var sessions = mock(EpochSessionService.class);
        when(sessions.executionIdentityCurrent(ACTOR_ID, 3)).thenReturn(identityCurrent);
        var permissions = mock(PermissionService.class);
        var actor = mock(PermissionService.PrincipalHandle.class);
        when(permissions.principalOf(ACTOR_ID)).thenReturn(actor);
        when(actor.functionalPermissions()).thenReturn(scanPermission
                ? Set.of(Permission.KNOWLEDGE_HEALTH_READ.code(), Permission.KNOWLEDGE_HEALTH_SCAN.code(),
                        Permission.SPACE_MANAGE_ALL.code())
                : Set.of(Permission.KNOWLEDGE_HEALTH_READ.code(), Permission.SPACE_MANAGE_ALL.code()));
        var spaces = mock(SpaceQueryService.class);
        var managedSpace = mock(SpaceRecord.class);
        when(managedSpace.getArchived()).thenReturn(false);
        when(spaces.findManaged(actor, SPACE_ID)).thenReturn(managedSpace);
        var view = PermissionScope.of(ACTOR_ID, (short) 3, List.of(SPACE_ID), List.of("1:7"));
        when(permissions.resolve(actor, PermissionService.PERM_VIEW)).thenReturn(view);
        var embedding = mock(EmbeddingControlService.class);
        when(embedding.lockShared()).thenReturn(new EmbeddingControl("ACTIVE", PROFILE.profileId(),
                PROFILE.fingerprint(), null, null, 7, null));
        var client = new TestClient(PROFILE);
        var registry = new EmbeddingClientRegistry(List.of(new EmbeddingProfileDefinition(PROFILE,
                new EmbeddingConnection("https://embedding.example.test", null, 5, 8))),
                EmbeddingRole.DOCUMENT, ignored -> client);
        var scans = mock(HealthScanMapper.class);
        when(scans.sources(SCAN_ID)).thenReturn(frozen);
        when(scans.currentReadableSources(SCAN_ID, SPACE_ID, List.of(SPACE_ID), List.of("1:7"), (short) 3,
                PROFILE.profileId(), PROFILE.fingerprint(), 7)).thenReturn(current);
        var versions = mock(DocumentVersionAccessService.class);
        when(versions.visible(any(PermissionService.PrincipalHandle.class), any(), any())).thenReturn(Set.copyOf(frozen));
        var access = new HealthScanExecutionAccess(sessions, permissions, spaces, embedding, registry, scans, versions);
        return new Fixture(access, sessions, embedding, scans, versions, spaces);
    }

    private static HealthScanRows.Task task() {
        var now = OffsetDateTime.parse("2026-12-12T12:00:00+08:00");
        return new HealthScanRows.Task(SCAN_ID, UUID.randomUUID(), ACTOR_ID, 3, SPACE_ID, PROFILE.profileId(), 7,
                HealthScanAdmissionPolicy.fingerprint(PROFILE.profileId(), PROFILE.fingerprint(), 7,
                        0.82, 100, 1000, 20, 100), 0.82, 100, 1000, 20, 100, "RUNNING", false,
                1, UUID.randomUUID(), now.plusSeconds(30), 1, now.plusMinutes(5), now, now, null);
    }

    private record Fixture(HealthScanExecutionAccess access, EpochSessionService sessions,
                           EmbeddingControlService embedding, HealthScanMapper scans,
                           DocumentVersionAccessService versions, SpaceQueryService spaces) {
    }

    private record TestClient(EmbeddingProfile profile) implements ProfileEmbeddingClient {
        @Override
        public EmbeddingRole role() {
            return EmbeddingRole.DOCUMENT;
        }

        @Override
        public com.zhishiku.kb.common.embedding.EmbeddingResult embed(List<String> texts) {
            throw new UnsupportedOperationException("健康扫描禁止调用模型");
        }
    }
}
