package com.zhishiku.kb.app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.OptionalDouble;

/** 有界健康扫描预算；缺少合法相似度阈值时扫描能力保持不可用。 */
@ConfigurationProperties("kb.health.scan")
public record HealthScanProperties(
        String minCosineSimilarity,
        @DefaultValue("1000")
        int sourceLimit,
        @DefaultValue("10000")
        int chunkLimit,
        @DefaultValue("20")
        int neighborsPerSource,
        @DefaultValue("1000")
        int candidateLimit,
        @DefaultValue("4")
        int maxActiveScans,
        @DefaultValue("2")
        int executorWorkers,
        @DefaultValue("2")
        int executorQueueCapacity,
        @DefaultValue("300")
        int deadlineSeconds,
        @DefaultValue("30")
        int leaseSeconds
) {
    public HealthScanProperties {
        requireBounded(sourceLimit, 1, 10_000, "source-limit");
        requireBounded(chunkLimit, 1, 10_000, "chunk-limit");
        requireBounded(neighborsPerSource, 1, 50, "neighbors-per-source");
        requireBounded(candidateLimit, 1, 10_000, "candidate-limit");
        requireBounded(maxActiveScans, 1, 16, "max-active-scans");
        requireBounded(executorWorkers, 1, 8, "executor-workers");
        requireBounded(executorQueueCapacity, 1, 64, "executor-queue-capacity");
        requireBounded(deadlineSeconds, 10, 3_600, "deadline-seconds");
        requireBounded(leaseSeconds, 5, 300, "lease-seconds");
        if (leaseSeconds >= deadlineSeconds) {
            throw new IllegalArgumentException("kb.health.scan 租约必须短于任务期限");
        }
        if ((long) chunkLimit * neighborsPerSource > 250_000) {
            throw new IllegalArgumentException("kb.health.scan 分块与近邻乘积超出有界扫描上限");
        }
    }

    public OptionalDouble configuredMinCosineSimilarity() {
        if (minCosineSimilarity == null || minCosineSimilarity.isBlank()) {
            return OptionalDouble.empty();
        }
        try {
            String normalized = minCosineSimilarity.strip();
            if (!normalized.matches("(?:0(?:\\.[0-9]+)?|1(?:\\.0+)?)")) {
                return OptionalDouble.empty();
            }
            double value = Double.parseDouble(normalized);
            return Double.isFinite(value) && value > 0 && value <= 1
                    ? OptionalDouble.of(value) : OptionalDouble.empty();
        } catch (NumberFormatException invalid) {
            return OptionalDouble.empty();
        }
    }

    private static void requireBounded(int value, int minimum, int maximum, String name) {
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException("kb.health.scan " + name + " 超出有界范围");
        }
    }
}
