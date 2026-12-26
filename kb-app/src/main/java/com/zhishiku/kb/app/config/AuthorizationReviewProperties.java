package com.zhishiku.kb.app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/** 授权期限与周期复核策略；所有授权有效性仍由 PostgreSQL 数据库时间判定。 */
@ConfigurationProperties(prefix = "kb.authorization-review")
public record AuthorizationReviewProperties(
        @DefaultValue("365")
        int maximumGrantDays,
        @DefaultValue("365")
        int defaultReviewCycleDays,
        @DefaultValue("30")
        int upcomingWindowDays
) {
    private static final int ABSOLUTE_MAXIMUM_GRANT_DAYS = 365;
    private static final List<Integer> REVIEW_CYCLE_DAYS = List.of(90, 180, 365);

    public AuthorizationReviewProperties {
        if (maximumGrantDays < 1 || maximumGrantDays > ABSOLUTE_MAXIMUM_GRANT_DAYS) {
            throw new IllegalArgumentException("kb.authorization-review.maximum-grant-days 必须在 1 至 365 天之间");
        }
        if (!REVIEW_CYCLE_DAYS.contains(defaultReviewCycleDays)) {
            throw new IllegalArgumentException("kb.authorization-review.default-review-cycle-days 只能为 90、180 或 365 天");
        }
        if (upcomingWindowDays < 0 || upcomingWindowDays > ABSOLUTE_MAXIMUM_GRANT_DAYS) {
            throw new IllegalArgumentException("kb.authorization-review.upcoming-window-days 必须在 0 至 365 天之间");
        }
    }

    public List<Integer> reviewCycleDays() {
        return REVIEW_CYCLE_DAYS;
    }
}
