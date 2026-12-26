package com.zhishiku.kb.app.space.model;

import com.zhishiku.kb.common.security.PrincipalType;

import java.time.OffsetDateTime;

/**
 * 空间授权行。{@code principalKey} 是 DDL 生成列的投影，用于响应与审计。
 */
public class SpaceAclRecord {

    private Long id;
    private Long spaceId;
    private Short principalType;
    private Long principalId;
    private String permission;
    private String principalKey;
    private String principalName;
    private OffsetDateTime expiresAt;
    private OffsetDateTime reviewDueAt;
    private OffsetDateTime lastReviewedAt;
    private Long revision;
    private Boolean active;
    private String reviewStatus;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getSpaceId() {
        return spaceId;
    }

    public void setSpaceId(Long spaceId) {
        this.spaceId = spaceId;
    }

    public Short getPrincipalType() {
        return principalType;
    }

    public void setPrincipalType(Short principalType) {
        this.principalType = principalType;
    }

    public Long getPrincipalId() {
        return principalId;
    }

    public void setPrincipalId(Long principalId) {
        this.principalId = principalId;
    }

    public String getPermission() {
        return permission;
    }

    public void setPermission(String permission) {
        this.permission = permission;
    }

    public String getPrincipalKey() {
        return principalKey;
    }

    public void setPrincipalKey(String principalKey) {
        this.principalKey = principalKey;
    }

    public String getPrincipalName() {
        return principalName;
    }

    public void setPrincipalName(String principalName) {
        this.principalName = principalName;
    }

    public OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(OffsetDateTime expiresAt) {
        this.expiresAt = expiresAt;
    }

    public OffsetDateTime getReviewDueAt() {
        return reviewDueAt;
    }

    public void setReviewDueAt(OffsetDateTime reviewDueAt) {
        this.reviewDueAt = reviewDueAt;
    }

    public OffsetDateTime getLastReviewedAt() {
        return lastReviewedAt;
    }

    public void setLastReviewedAt(OffsetDateTime lastReviewedAt) {
        this.lastReviewedAt = lastReviewedAt;
    }

    public Long getRevision() {
        return revision;
    }

    public void setRevision(Long revision) {
        this.revision = revision;
    }

    public Boolean getActive() {
        return active;
    }

    public void setActive(Boolean active) {
        this.active = active;
    }

    public String getReviewStatus() {
        return reviewStatus;
    }

    public void setReviewStatus(String reviewStatus) {
        this.reviewStatus = reviewStatus;
    }

    public PrincipalType principalTypeEnum() {
        for (PrincipalType type : PrincipalType.values()) {
            if (Short.valueOf(type.code()).equals(principalType)) return type;
        }
        throw new IllegalStateException("未知主体类型: " + principalType);
    }
}
