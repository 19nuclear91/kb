package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.config.HealthScanProperties;
import com.zhishiku.kb.app.embedding.service.EmbeddingControlService;
import com.zhishiku.kb.app.mapper.health.HealthScanMapper;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.common.embedding.EmbeddingClientRegistry;
import com.zhishiku.kb.common.embedding.EmbeddingConnection;
import com.zhishiku.kb.common.embedding.EmbeddingControl;
import com.zhishiku.kb.common.embedding.EmbeddingProfile;
import com.zhishiku.kb.common.embedding.EmbeddingProfileDefinition;
import com.zhishiku.kb.common.embedding.EmbeddingRole;
import com.zhishiku.kb.common.embedding.ProfileEmbeddingClient;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HealthScanReadinessTest {
    private static final String PROFILE_ID = "remote-v1";
    private static final EmbeddingProfile REMOTE = profile(PROFILE_ID, "remote", "provider-model", "text-v1");

    @Test
    void acceptsOnlyMatchingActiveRemoteProfileAndSpaceIndexEpoch() {
        var control = active(REMOTE, 7);
        var fixture = fixture("0.82", control, REMOTE, true);

        var plan = fixture.readiness().require(29);

        assertThat(plan.embeddingProfileId()).isEqualTo(PROFILE_ID);
        assertThat(plan.embeddingFingerprint()).isEqualTo(REMOTE.fingerprint());
        assertThat(plan.embeddingEpoch()).isEqualTo(7);
        assertThat(plan.minCosineSimilarity()).isEqualTo(0.82);
        verify(fixture.mapper()).hasMatchingCurrentIndex(29, PROFILE_ID, REMOTE.fingerprint(), 7);
    }

    @Test
    void rejectsMissingThresholdAndDoesNotQueryIndex() {
        var fixture = fixture(null, active(REMOTE, 7), REMOTE, true);

        assertUnavailable(fixture, 29);
        verify(fixture.mapper(), never()).hasMatchingCurrentIndex(29, PROFILE_ID, REMOTE.fingerprint(), 7);
    }

    @Test
    void rejectsMaintenanceLocalProfileAndUnavailableEmbeddingClient() {
        var maintenance = new EmbeddingControl("REBUILDING", null, null, PROFILE_ID,
                REMOTE.fingerprint(), 7, UUID.randomUUID());
        assertUnavailable(fixture("0.8", maintenance, REMOTE, true), 29);

        var local = profile("local-v1", "local", "local", "local-hash-v1");
        assertUnavailable(fixture("0.8", active(local, 7), local, true), 29);

        var mismatched = new EmbeddingControl("ACTIVE", PROFILE_ID, "0".repeat(64), null,
                null, 7, null);
        assertUnavailable(fixture("0.8", mismatched, REMOTE, true), 29);
    }

    @Test
    void rejectsSpaceWithoutMatchingProfileEpochIndexAndInvalidSpace() {
        assertUnavailable(fixture("0.8", active(REMOTE, 7), REMOTE, false), 29);
        assertThatThrownBy(() -> fixture("0.8", active(REMOTE, 7), REMOTE, true)
                .readiness().require(0)).isInstanceOf(HealthFailure.class)
                .extracting(error -> ((HealthFailure) error).status()).isEqualTo(400);
    }

    @Test
    void configFingerprintChangesWithThresholdProfileEpochAndBoundedScanLimits() {
        var fixture = fixture("0.82", active(REMOTE, 7), REMOTE, true);
        var first = fixture.readiness().require(29);
        String fingerprint = HealthScanAdmissionPolicy.fingerprint(first);
        var changed = new HealthScanAdmissionPolicy.Plan(first.embeddingProfileId(), first.embeddingFingerprint(),
                first.embeddingEpoch() + 1, first.minCosineSimilarity(), first.sourceLimit(), first.chunkLimit(),
                first.neighborsPerSource(), first.candidateLimit(), first.maxActiveScans(), first.executorWorkers(),
                first.executorQueueCapacity(), first.deadlineSeconds(), first.leaseSeconds());

        assertThat(fingerprint).hasSize(64).isNotEqualTo(HealthScanAdmissionPolicy.fingerprint(changed));
        assertThat(fingerprint).isEqualTo(HealthScanAdmissionPolicy.fingerprint(first));
    }

    private static void assertUnavailable(Fixture fixture, long spaceId) {
        assertThatThrownBy(() -> fixture.readiness().require(spaceId))
                .isInstanceOf(HealthFailure.class)
                .extracting(error -> ((HealthFailure) error).status()).isEqualTo(503);
    }

    private static Fixture fixture(String threshold, EmbeddingControl control, EmbeddingProfile registryProfile,
                                   boolean indexMatches) {
        var embedding = mock(EmbeddingControlService.class);
        var mapper = mock(HealthScanMapper.class);
        when(embedding.lockShared()).thenReturn(control);
        when(mapper.hasMatchingCurrentIndex(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyLong())).thenReturn(indexMatches);
        var client = new TestClient(registryProfile);
        var registry = new EmbeddingClientRegistry(List.of(definition(registryProfile)), EmbeddingRole.DOCUMENT,
                ignored -> client);
        var properties = new HealthScanProperties(threshold, 1_000, 10_000, 20, 1_000,
                4, 2, 2, 300, 30);
        return new Fixture(new HealthScanReadiness(properties, embedding, registry, mapper), mapper);
    }

    private static EmbeddingControl active(EmbeddingProfile profile, long epoch) {
        return new EmbeddingControl("ACTIVE", profile.profileId(), profile.fingerprint(), null, null, epoch, null);
    }

    private static EmbeddingProfile profile(String id, String provider, String modelSource, String model) {
        return new EmbeddingProfile(id, provider, modelSource, model, "v1", 1024, "cosine",
                "identity-v1", "identity-v1", "query", "document",
                "local".equals(provider) ? "local-hash-v1" : "embeddings-v1");
    }

    private static EmbeddingProfileDefinition definition(EmbeddingProfile profile) {
        String endpoint = "local".equals(profile.provider()) ? null : "https://embedding.example.test";
        return new EmbeddingProfileDefinition(profile, new EmbeddingConnection(endpoint, null, 5, 8));
    }

    private record Fixture(HealthScanReadiness readiness, HealthScanMapper mapper) {
    }

    private record TestClient(EmbeddingProfile profile) implements ProfileEmbeddingClient {
        @Override
        public EmbeddingRole role() {
            return EmbeddingRole.DOCUMENT;
        }

        @Override
        public com.zhishiku.kb.common.embedding.EmbeddingResult embed(List<String> texts) {
            throw new UnsupportedOperationException("扫描准入不能调用嵌入模型");
        }
    }
}
