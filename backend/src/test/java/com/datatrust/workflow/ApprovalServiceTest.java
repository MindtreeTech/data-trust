package com.datatrust.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class ApprovalServiceTest {

    @Test
    void ageText() {
        Instant now = Instant.parse("2026-12-28T10:00:00Z");
        assertThat(ApprovalService.age(now.minusSeconds(30), now)).isEqualTo("1 min");
        assertThat(ApprovalService.age(now.minusSeconds(12 * 60), now)).isEqualTo("12 min");
        assertThat(ApprovalService.age(now.minusSeconds(5 * 3600), now)).isEqualTo("5 h");
        assertThat(ApprovalService.age(now.minusSeconds(26 * 3600), now)).isEqualTo("1 day");
        assertThat(ApprovalService.age(now.minusSeconds(50 * 3600), now)).isEqualTo("2 days");
    }

    @Test
    void ownersNotified() {
        assertThat(ApprovalService.allNotified("4 of 6")).isFalse();
        assertThat(ApprovalService.allNotified("6 of 6")).isTrue();
        assertThat(ApprovalService.allNotified(null)).isFalse();
    }
}
