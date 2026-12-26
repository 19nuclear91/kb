package com.zhishiku.kb.app.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthorizationReviewPropertiesTest {
    @Test
    void documentedDefaultsAndReviewCyclesAreAvailable() {
        AuthorizationReviewProperties properties = new AuthorizationReviewProperties(365, 365, 30);

        assertThat(properties.maximumGrantDays()).isEqualTo(365);
        assertThat(properties.defaultReviewCycleDays()).isEqualTo(365);
        assertThat(properties.upcomingWindowDays()).isEqualTo(30);
        assertThat(properties.reviewCycleDays()).containsExactly(90, 180, 365);
    }

    @Test
    void maximumGrantMayOnlyBeLoweredWithinTheHardLimit() {
        assertThat(new AuthorizationReviewProperties(90, 180, 30).maximumGrantDays()).isEqualTo(90);

        assertThatThrownBy(() -> new AuthorizationReviewProperties(0, 365, 30))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maximum-grant-days");
        assertThatThrownBy(() -> new AuthorizationReviewProperties(366, 365, 30))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maximum-grant-days");
    }

    @Test
    void defaultReviewCycleAndUpcomingWindowAreBounded() {
        assertThatThrownBy(() -> new AuthorizationReviewProperties(365, 91, 30))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("default-review-cycle-days");
        assertThatThrownBy(() -> new AuthorizationReviewProperties(365, 365, -1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("upcoming-window-days");
        assertThatThrownBy(() -> new AuthorizationReviewProperties(365, 365, 366))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("upcoming-window-days");
    }
}
