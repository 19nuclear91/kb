package com.zhishiku.kb.worker.parse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

class DoclingProtocolFixtureTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void v1SuccessFixtureContainsExpectedContract() throws IOException {
        JsonNode root = mapper.readTree(getClass().getResourceAsStream(
                "/docling/v1-success.json"));

        assertThat(root.path("status").asText()).isEqualTo("success");
        assertThat(root.path("document").path("json_content").isMissingNode()).isFalse();
        assertThat(root.path("document").path("json_content").path("body")
                .path("children").isArray()).isTrue();
        assertThat(root.path("document").path("json_content").path("texts").get(0)
                .path("prov").get(0)
                .path("page_no").asInt()).isEqualTo(1);
    }
}
