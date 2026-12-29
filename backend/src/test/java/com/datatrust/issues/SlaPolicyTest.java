package com.datatrust.issues;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.datatrust.common.time.BusinessCalendar;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class SlaPolicyTest {

    static final ZoneId SYD = ZoneId.of("Australia/Sydney");
    final SlaPolicy sla = new SlaPolicy(new BusinessCalendar(SYD));

    static Instant syd(String local) {
        return LocalDateTime.parse(local).atZone(SYD).toInstant();
    }

    @Test
    void dueTimesBySeverity() {
        Instant created = syd("2026-12-28T10:00");
        assertThat(sla.dueAt(created, "CRITICAL")).isEqualTo(syd("2026-12-28T14:00"));
        assertThat(sla.dueAt(created, "MEDIUM")).isEqualTo(syd("2026-12-31T10:00"));
        assertThat(sla.dueAt(created, "LOW")).isEqualTo(syd("2027-01-11T10:00"));
        assertThatThrownBy(() -> SlaPolicy.businessMinutes("HIGH")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pastInHoursAndDays() {
        Instant due = syd("2026-12-28T10:00");
        var hours = sla.describe(due, syd("2026-12-28T13:00"), null, false);
        assertThat(hours.state()).isEqualTo("PAST");
        assertThat(hours.text()).isEqualTo("Past by 3 h");
        var days = sla.describe(due, syd("2026-12-30T10:00"), null, false);
        assertThat(days.text()).isEqualTo("Past by 2 d");
    }

    @Test
    void hoursLeftWhenLessThanOneBusinessDay() {
        var s = sla.describe(syd("2026-12-28T15:00"), syd("2026-12-28T13:00"), null, false);
        assertThat(s.state()).isEqualTo("DUE");
        assertThat(s.text()).isEqualTo("2 h left");
    }

    @Test
    void daysLeftOtherwise() {
        var s = sla.describe(syd("2026-12-30T12:00"), syd("2026-12-28T10:00"), null, false);
        assertThat(s.state()).isEqualTo("OK");
        assertThat(s.text()).isEqualTo("3 days left");
        var one = sla.describe(syd("2026-12-29T10:00"), syd("2026-12-28T10:00"), null, false);
        assertThat(one.text()).isEqualTo("1 day left");
    }

    @Test
    void closedIssuesReportMetOrMissed() {
        Instant due = syd("2026-12-28T14:00");
        assertThat(sla.describe(due, syd("2026-12-29T10:00"), syd("2026-12-28T13:00"), true).text()).isEqualTo("Met");
        var missed = sla.describe(due, syd("2026-12-29T10:00"), syd("2026-12-28T16:00"), true);
        assertThat(missed.state()).isEqualTo("PAST");
        assertThat(missed.text()).isEqualTo("Missed");
    }
}
