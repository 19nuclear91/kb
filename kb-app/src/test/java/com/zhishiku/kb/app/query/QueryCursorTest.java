package com.zhishiku.kb.app.query;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QueryCursorTest {
    @Test
    void bindsFiltersAndKindWithoutSerializingOriginalSearchValues() {
        var filters = QueryParameters.filters("target", 7, "q", "sensitive-name");
        String token = QueryCursor.encode("users", filters, 12);
        assertThat(new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8)).doesNotContain(
                "sensitive-name");
        var cursor = QueryCursor.decode(token, "users");
        assertThat(cursor.id()).isEqualTo(12);
        cursor.verify("users", filters);
        assertThatThrownBy(() -> cursor.verify("users", QueryParameters.filters("target", 8)))
                .isInstanceOf(QueryException.class);
        assertThatThrownBy(() -> QueryCursor.decode(token, "roles")).isInstanceOf(QueryException.class);
    }

    @Test
    void rejectsOversizedDuplicateTrailingAndCoercedCursorFields() {
        String valid = new String(Base64.getUrlDecoder().decode(QueryCursor.encode("users", Map.of(), 3)),
                StandardCharsets.UTF_8);
        for (String json : List.of(valid + "{}", valid.replace("\"id\":3", "\"id\":3,\"id\":4"),
                valid.replace("\"id\":3", "\"id\":3.0"), valid.replace("\"id\":3", "\"id\":0"),
                valid.replace("\"id\":3", "\"id\":9223372036854775808"),
                valid.replace("\"id\":3", "\"id\":3,\"unknown\":true"))) {
            String token =
                    Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
            assertThatThrownBy(() -> QueryCursor.decode(token, "users")).isInstanceOf(QueryException.class);
        }
        assertThatThrownBy(() -> QueryCursor.decode("A".repeat(2732), "users")).isInstanceOf(QueryException.class);
    }

    @Test
    void preservesAuditWindowAndPageUsesOnlyLastVisibleRow() {
        Instant from = Instant.parse("2026-10-10T00:00:00Z"), to = Instant.parse("2026-10-17T00:00:00Z");
        String token = QueryCursor.encode("audit", Map.of(), 8, from.plusSeconds(1), from, to);
        assertThat(QueryCursor.decode(token, "audit").from()).isEqualTo(from);
        assertThat(QueryCursor.decode(token, "audit").to()).isEqualTo(to);
        String audit = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
        String extra = audit.replace("\"id\":8", "\"id\":8,\"position\":0");
        String mixed = Base64.getUrlEncoder().withoutPadding().encodeToString(extra.getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> QueryCursor.decode(mixed, "audit")).isInstanceOf(QueryException.class);
        var page = QueryPage.slice(List.of(1L, 2L, 3L), 2, id -> QueryCursor.encode("users", Map.of(), id));
        assertThat(page.items()).containsExactly(1L, 2L);
        assertThat(QueryCursor.decode(page.nextCursor(), "users").id()).isEqualTo(2);
        assertThat(QueryPage.slice(List.of(), 20, Object::toString).nextCursor()).isNull();
    }

    @Test
    void compositeImpactChangeCursorBindsEventPositionAndIdentity() {
        var filters = QueryParameters.filters("actor", 7L, "task", 19L, "limit", 20);
        String token = QueryCursor.encode("answer-card-impact-changes", filters, 33, 9007199254740995L);
        var cursor = QueryCursor.decode(token, "answer-card-impact-changes");

        assertThat(cursor.id()).isEqualTo(33);
        assertThat(cursor.position()).isEqualTo(9007199254740995L);
        cursor.verify("answer-card-impact-changes", filters);
        assertThatThrownBy(() -> cursor.verify("answer-card-impact-changes",
                QueryParameters.filters("actor", 8L, "task", 19L, "limit", 20))).isInstanceOf(QueryException.class);
        assertThatThrownBy(() -> cursor.verify("answer-card-impact-changes",
                QueryParameters.filters("actor", 7L, "task", 20L, "limit", 20))).isInstanceOf(QueryException.class);
        assertThatThrownBy(() -> QueryCursor.decode(QueryCursor.encode("other", filters, 33),
                "answer-card-impact-changes")).isInstanceOf(QueryException.class);
        assertThatThrownBy(() -> QueryCursor.decode(QueryCursor.encode("answer-card-impact-changes", filters, 33),
                "answer-card-impact-changes")).isInstanceOf(QueryException.class);
    }

    @Test
    void authorizationReviewCursorBindsCombinedGrantAndSourceRank() {
        var filters = QueryParameters.filters("actorUserId", 7L, "type", "SPACE_ACL", "status", "REVIEW_DUE");
        String token = QueryCursor.encode("authorization-review", filters, 41L, 3L);
        var cursor = QueryCursor.decode(token, "authorization-review");

        assertThat(cursor.id()).isEqualTo(41L);
        assertThat(cursor.position()).isEqualTo(3L);
        cursor.verify("authorization-review", filters);
        assertThatThrownBy(() -> cursor.verify("authorization-review",
                QueryParameters.filters("actorUserId", 8L, "type", "SPACE_ACL", "status", "REVIEW_DUE")))
                .isInstanceOf(QueryException.class);
        assertThatThrownBy(() -> QueryCursor.decode(QueryCursor.encode("authorization-review", filters, 41L),
                "authorization-review")).isInstanceOf(QueryException.class);
        String invalidRank = QueryCursor.encode("authorization-review", filters, 41L, 4L);
        assertThat(QueryCursor.decode(invalidRank, "authorization-review").position()).isEqualTo(4L);
    }
}
