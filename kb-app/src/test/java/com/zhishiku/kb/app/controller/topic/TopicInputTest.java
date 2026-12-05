package com.zhishiku.kb.app.controller.topic;

import com.zhishiku.kb.common.api.ApiException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TopicInputTest {
    @Test
    void exactIdsOrderedSelectionAndHeaderOnlyRequestAreAccepted() {
        var result = TopicInput.create(input("""
                {"scopeType":"DOCUMENTS","documentIds":["9223372036854775807","2"]}
                """), " request ");
        assertThat(result.requestId()).isEqualTo("request");
        assertThat(result.title()).isEqualTo("专题研究");
        assertThat(result.scope().ids()).containsExactly(Long.MAX_VALUE, 2L);
    }

    @Test
    void malformedOrConflictingPayloadNeverBecomesPartialScope() {
        for (String body : List.of(
                "{\"requestId\":\"r\",\"scopeType\":\"SPACES\",\"spaceIds\":[\"1\"],\"documentIds\":null}",
                "{\"requestId\":\"r\",\"scopeType\":\"SPACES\",\"spaceIds\":[1]}",
                "{\"requestId\":\"r\",\"scopeType\":\"SPACES\",\"spaceIds\":[\"1\",\"1\"]}",
                "{\"requestId\":\"r\",\"scopeType\":\"SPACES\",\"spaceIds\":[]}",
                "{\"requestId\":\"r\",\"scopeType\":\"SPACES\",\"spaceIds\":[\"01\"]}",
                "{\"requestId\":\"r\",\"scopeType\":\"SPACES\",\"spaceIds\":[\"9223372036854775808\"]}",
                "{\"requestId\":\"r\",\"scopeType\":\"SPACES\",\"spaceIds\":[\"1\"],\"userId\":1}",
                "{\"requestId\":\"r\",\"requestId\":\"r\",\"scopeType\":\"SPACES\",\"spaceIds\":[\"1\"]}",
                "{\"requestId\":\"r\",\"scopeType\":\"SPACES\",\"spaceIds\":[\"1\"]} {}")) {
            assertThatThrownBy(() -> TopicInput.create(input(body), null)).isInstanceOf(ApiException.class);
        }
        assertThatThrownBy(() -> TopicInput.create(input(selection("SPACES", 1)), "other"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void hardBoundariesAndActualBodySizeAreEnforced() {
        assertThat(TopicInput.create(input(selection("SPACES", 5)), null).scope().ids()).hasSize(5);
        assertThat(TopicInput.create(input(selection("DOCUMENTS", 50)), null).scope().ids()).hasSize(50);
        assertThatThrownBy(() -> TopicInput.create(input(selection("SPACES", 6)), null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> TopicInput.create(input(selection("DOCUMENTS", 51)), null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> TopicInput.create(input(" ".repeat(16385)), null))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.httpStatus()).isEqualTo(413));
    }

    @Test
    void candidateValuesAreNotCoerced() {
        assertThat(TopicInput.candidates(input("{}" )).limit()).isEqualTo(20);
        for (String body : List.of("{\"limit\":1.0}", "{\"limit\":\"1\"}", "{\"limit\":101}",
                "{\"keyword\":null}", "{\"cursor\":\"\"}", "{\"keyword\":\"" + "a".repeat(101) + "\"}")) {
            assertThatThrownBy(() -> TopicInput.candidates(input(body))).isInstanceOf(ApiException.class);
        }
    }

    private static String selection(String type, int count) {
        return "{\"requestId\":\"r\",\"scopeType\":\"" + type + "\",\""
                + (type.equals("SPACES") ? "spaceIds" : "documentIds") + "\":["
                + LongStream.rangeClosed(1, count).mapToObj(value -> "\"" + value + "\"").collect(Collectors.joining(",")) + "]}";
    }

    private static ByteArrayInputStream input(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
    }
}
