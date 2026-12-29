package com.datatrust.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.datatrust.common.time.BusinessCalendar;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class BusinessCalendarTest {

    static final ZoneId SYD = ZoneId.of("Australia/Sydney");
    final BusinessCalendar cal = new BusinessCalendar(SYD);

    static Instant syd(String local) {
        return LocalDateTime.parse(local).atZone(SYD).toInstant();
    }

    @Test
    void addsHoursWithinTheSameDay() {
        // 2026-12-28 is a Monday
        assertThat(cal.plusBusinessHours(syd("2026-12-28T10:00"), 4)).isEqualTo(syd("2026-12-28T14:00"));
    }

    @Test
    void rollsOverToTheNextBusinessDay() {
        assertThat(cal.plusBusinessHours(syd("2026-12-28T15:00"), 4)).isEqualTo(syd("2026-12-29T11:00"));
    }

    @Test
    void skipsTheWeekend() {
        // Friday 2027-01-01 15:00 + 4 business hours -> Monday 2027-01-04 11:00
        assertThat(cal.plusBusinessHours(syd("2027-01-01T15:00"), 4)).isEqualTo(syd("2027-01-04T11:00"));
    }

    @Test
    void startOutsideHoursStartsAtNextOpening() {
        assertThat(cal.plusBusinessHours(syd("2026-12-28T07:30"), 1)).isEqualTo(syd("2026-12-28T10:00"));
        assertThat(cal.plusBusinessHours(syd("2026-12-28T19:00"), 1)).isEqualTo(syd("2026-12-29T10:00"));
        assertThat(cal.plusBusinessHours(syd("2027-01-02T12:00"), 2)).isEqualTo(syd("2027-01-04T11:00"));
    }

    @Test
    void businessDaysAreEightHours() {
        assertThat(cal.plusBusinessDays(syd("2026-12-28T10:00"), 3)).isEqualTo(syd("2026-12-31T10:00"));
        assertThat(cal.plusBusinessDays(syd("2026-12-28T10:00"), 10)).isEqualTo(syd("2027-01-11T10:00"));
    }

    @Test
    void subtractsBusinessTime() {
        assertThat(cal.plusBusinessMinutes(syd("2026-12-28T11:00"), -180)).isEqualTo(syd("2026-12-25T16:00"));
        assertThat(cal.plusBusinessMinutes(syd("2026-12-29T10:00"), -60)).isEqualTo(syd("2026-12-29T09:00"));
        assertThat(cal.plusBusinessMinutes(syd("2026-12-27T12:00"), -30)).isEqualTo(syd("2026-12-25T16:30"));
    }

    @Test
    void countsBusinessMinutesBetween() {
        assertThat(cal.businessMinutesBetween(syd("2026-12-28T10:00"), syd("2026-12-28T12:30"))).isEqualTo(150);
        assertThat(cal.businessMinutesBetween(syd("2027-01-01T16:00"), syd("2027-01-04T10:00"))).isEqualTo(120);
        assertThat(cal.businessMinutesBetween(syd("2026-12-28T18:00"), syd("2026-12-29T08:00"))).isZero();
        assertThat(cal.businessMinutesBetween(syd("2026-12-28T12:30"), syd("2026-12-28T10:00"))).isEqualTo(-150);
    }

    @Test
    void addAndBetweenAreConsistent() {
        Instant start = syd("2026-12-30T13:17");
        for (long m : new long[] {1, 59, 240, 479, 480, 1440, 4800}) {
            Instant end = cal.plusBusinessMinutes(start, m);
            assertThat(cal.businessMinutesBetween(start, end)).as("minutes %d", m).isEqualTo(m);
            assertThat(cal.plusBusinessMinutes(end, -m)).as("inverse %d", m).isEqualTo(start);
        }
    }
}
