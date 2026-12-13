package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.config.HealthScanProperties;
import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.common.embedding.EmbeddingControl;
import com.zhishiku.kb.common.embedding.EmbeddingProfile;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 把固定预算与已激活向量身份投影为一次扫描可复用的准入快照。 */
public final class HealthScanAdmissionPolicy {
    private HealthScanAdmissionPolicy() {
    }

    public static Plan requireProfile(
            HealthScanProperties properties,
            EmbeddingControl control,
            EmbeddingProfile profile
    ) {
        var threshold = properties.configuredMinCosineSimilarity();
        if (threshold.isEmpty() || control == null || !control.active() || profile == null
                || !profile.hasIdentity(control.activeProfileId(), control.activeFingerprint())
                || isLocal(profile)) {
            throw HealthFailure.unavailable();
        }

        return new Plan(profile.profileId(), profile.fingerprint(), control.epoch(), threshold.getAsDouble(),
                properties.sourceLimit(), properties.chunkLimit(), properties.neighborsPerSource(),
                properties.candidateLimit(), properties.maxActiveScans(), properties.executorWorkers(),
                properties.executorQueueCapacity(), properties.deadlineSeconds(), properties.leaseSeconds());
    }

    public static String fingerprint(Plan plan) {
        return fingerprint(plan.embeddingProfileId(), plan.embeddingFingerprint(), plan.embeddingEpoch(),
                plan.minCosineSimilarity(), plan.sourceLimit(), plan.chunkLimit(), plan.neighborsPerSource(),
                plan.candidateLimit());
    }

    public static String fingerprint(HealthScanRows.Task task, String embeddingFingerprint) {
        return fingerprint(task.embeddingProfileId(), embeddingFingerprint, task.embeddingEpoch(),
                task.minCosineSimilarity(), task.sourceLimit(), task.chunkLimit(), task.neighborsPerSource(),
                task.candidateLimit());
    }

    static String fingerprint(String profileId, String profileFingerprint, long embeddingEpoch,
                              double threshold, int sourceLimit, int chunkLimit, int neighborsPerSource,
                              int candidateLimit) {
        String value = String.join("|", "health-scan-v1", profileId, profileFingerprint,
                Long.toString(embeddingEpoch), Double.toString(threshold), Integer.toString(sourceLimit),
                Integer.toString(chunkLimit), Integer.toString(neighborsPerSource), Integer.toString(candidateLimit));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }

    private static boolean isLocal(EmbeddingProfile profile) {
        return "local".equals(profile.profileId()) || "local".equals(profile.provider())
                || "local".equals(profile.modelSource()) || "local-hash-v1".equals(profile.model());
    }

    public record Plan(
            String embeddingProfileId,
            String embeddingFingerprint,
            long embeddingEpoch,
            double minCosineSimilarity,
            int sourceLimit,
            int chunkLimit,
            int neighborsPerSource,
            int candidateLimit,
            int maxActiveScans,
            int executorWorkers,
            int executorQueueCapacity,
            int deadlineSeconds,
            int leaseSeconds
    ) {
    }
}
