package com.zhishiku.kb.app.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HealthScanPropertiesTest {
    @Test
    void defaultsArePositiveBoundedAndKeepThresholdUnconfigured() {
        var properties = defaults(null);

        assertThat(properties.configuredMinCosineSimilarity()).isEmpty();
        assertThat(properties.sourceLimit()).isEqualTo(1_000);
        assertThat(properties.chunkLimit()).isEqualTo(10_000);
        assertThat(properties.neighborsPerSource()).isEqualTo(20);
        assertThat(properties.candidateLimit()).isEqualTo(1_000);
        assertThat(properties.maxActiveScans()).isEqualTo(4);
        assertThat(properties.executorWorkers()).isEqualTo(2);
        assertThat(properties.executorQueueCapacity()).isEqualTo(2);
        assertThat(properties.deadlineSeconds()).isEqualTo(300);
        assertThat(properties.leaseSeconds()).isEqualTo(30);
    }

    @Test
    void thresholdAcceptsOnlyFiniteValuesAboveZeroAndAtMostOne() {
        assertThat(defaults("0.0001").configuredMinCosineSimilarity().orElseThrow()).isEqualTo(0.0001);
        assertThat(defaults("1").configuredMinCosineSimilarity().orElseThrow()).isEqualTo(1.0);
        for (String value : new String[]{"", "not-a-number", "0", "-0.1", "1.0001", "NaN", "Infinity"}) {
            assertThat(defaults(value).configuredMinCosineSimilarity()).as("threshold %s", value).isEmpty();
        }
    }

    @Test
    void capacityAndDeadlineMustRemainWithinHardBounds() {
        assertThatThrownBy(() -> new HealthScanProperties("0.8", 10_001, 10_000, 20, 1_000, 4,
                2, 2, 300, 30)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HealthScanProperties("0.8", 1_000, 10_000, 20, 1_000, 4,
                2, 2, 30, 30)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HealthScanProperties("0.8", 1_000, 10_000, 50, 1_000, 4,
                2, 2, 300, 30)).isInstanceOf(IllegalArgumentException.class);
    }

    private static HealthScanProperties defaults(String threshold) {
        return new HealthScanProperties(threshold, 1_000, 10_000, 20, 1_000, 4, 2, 2, 300, 30);
    }
}
