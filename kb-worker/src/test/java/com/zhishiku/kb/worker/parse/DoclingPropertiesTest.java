package com.zhishiku.kb.worker.parse;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DoclingPropertiesTest {

    @Test
    void missingEndpointOrKeyKeepsAdapterUnavailable() {
        var properties = new DoclingProperties();

        assertThat(properties.isConfigured()).isFalse();
    }

    @Test
    void validEndpointAndKeyEnableAdapterConfiguration() {
        var properties = new DoclingProperties(
                "http://docling.internal:5001/",
                "secret",
                10,
                900,
                32L * 1024 * 1024,
                64,
                "1.43.0");

        assertThat(properties.isConfigured()).isTrue();
        assertThat(properties.baseUrl()).isEqualTo("http://docling.internal:5001/");
        assertThat(properties.parserVersion()).isEqualTo("1.43.0");
    }

    @Test
    void invalidEndpointAndBoundsAreRejected() {
        assertThatThrownBy(() -> new DoclingProperties(
                "ftp://docling.internal:5001", "secret", 10, 900,
                32L * 1024 * 1024, 64, "1.43.0"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DoclingProperties(
                "http://docling.internal:5001", "secret", -1, 900,
                32L * 1024 * 1024, 64, "1.43.0"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DoclingProperties(
                "http://docling.internal:5001", "secret", 0, 900,
                32L * 1024 * 1024, 64, "1.43.0"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DoclingProperties(
                "http://docling.internal:5001", "secret", 10, 900,
                32L * 1024 * 1024, 129, "1.43.0"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DoclingProperties(
                "http://docling.internal:5001", "secret", 10, 900,
                32L * 1024 * 1024, 1024L, 64, "1.42.0"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
