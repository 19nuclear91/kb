package com.zhishiku.kb.app.auth;

import com.zhishiku.kb.app.auth.model.Permission;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class PermissionCatalogTest {
    @Test
    void catalogContainsFortyTwoUniqueExactCodes() {
        assertThat(Permission.codes()).hasSize(44).doesNotHaveDuplicates()
                .contains("document:security-level:write", "embedding:read", "embedding:rebuild",
                        "audit:read", "identity:external:read", "ai:usage:read", "ai:audit:read", "operations:reports:read",
                        "document:tag:read", "document:tag:write", "identity:lifecycle:read",
                        "identity:lifecycle:manage", "identity:lifecycle:restore", "identity:emergency:manage",
                        "knowledge:gap:read", "knowledge:gap:assign", "knowledge:gap:handle", "knowledge:gap:close",
                        "search:term:read", "search:term:write", "authorization:diagnose",
                        "answer:card:write", "answer:card:review", "knowledge:health:read",
                        "knowledge:health:scan", "knowledge:gap:topic:manage",
                        "authorization:review:read", "authorization:review:act");
        for (Permission permission : Permission.values()) {
            assertThat(permission.code()).isNotBlank().doesNotContainPattern("\\s|\\*");
        }
        assertThat(Permission.contains("space:*")).isFalse();
        assertThat(Permission.contains("knowledge:gap:*")).isFalse();
        assertThat(Permission.contains("knowledge:gap")).isFalse();
        assertThat(Permission.contains("KNOWLEDGE:GAP:READ")).isFalse();
        assertThat(Permission.contains("search:term:*")).isFalse();
        assertThat(Permission.contains("answer:card:*")).isFalse();
        assertThat(Permission.contains("knowledge:health:*")).isFalse();
        assertThat(Permission.contains("knowledge:gap:topic:*")).isFalse();
    }

    @Test
    void managementReviewScopeIsExplicitForEveryCatalogEntry() {
        assertThat(Arrays.stream(Permission.values())
                .filter(Permission::managementReviewScope)
                .map(Permission::code)
                .toList())
                .hasSize(43)
                .containsExactlyInAnyOrder(
                        "identity:user:read", "identity:user:write", "identity:user:password",
                        "identity:clearance:write", "identity:role:read", "identity:role:assign",
                        "identity:role:write", "identity:dept:read", "identity:dept:write",
                        "identity:external:write", "identity:external:read", "identity:lifecycle:read",
                        "identity:lifecycle:manage", "identity:lifecycle:restore", "identity:emergency:manage",
                        "identity:audit:read", "audit:read", "ai:usage:read", "ai:audit:read",
                        "operations:reports:read", "space:create", "space:manage-all", "space:grant-manage",
                        "parse:deadletter:replay", "authorization:diagnose", "authorization:review:read",
                        "authorization:review:act", "document:security-level:write", "document:tag:read",
                        "document:tag:write", "search:term:read", "search:term:write", "answer:card:write",
                        "answer:card:review", "embedding:read", "embedding:rebuild", "knowledge:health:read",
                        "knowledge:health:scan", "knowledge:gap:read", "knowledge:gap:assign",
                        "knowledge:gap:handle", "knowledge:gap:close", "knowledge:gap:topic:manage");
        assertThat(Permission.PARSE_DEADLETTER_READ.managementReviewScope()).isFalse();
    }
}
