package com.datatrust.common.time;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Business-time arithmetic for SLAs: Monday to Friday, 09:00 to 17:00 in the business time zone
 * ({@code BUSINESS_TZ}). One business day is 8 business hours. Public holidays are not modelled.
 */
public final class BusinessCalendar {

    public static final LocalTime OPEN = LocalTime.of(9, 0);
    public static final LocalTime CLOSE = LocalTime.of(17, 0);
    public static final long MINUTES_PER_DAY = Duration.between(OPEN, CLOSE).toMinutes();

    private final ZoneId zone;

    public BusinessCalendar(ZoneId zone) {
        this.zone = zone;
    }

    public ZoneId zone() {
        return zone;
    }

    public static boolean isWorkday(LocalDate date) {
        DayOfWeek d = date.getDayOfWeek();
        return d != DayOfWeek.SATURDAY && d != DayOfWeek.SUNDAY;
    }

    public Instant plusBusinessHours(Instant start, long hours) {
        return plusBusinessMinutes(start, hours * 60);
    }

    public Instant plusBusinessDays(Instant start, long days) {
        return plusBusinessMinutes(start, days * MINUTES_PER_DAY);
    }

    /** Adds (or, when negative, subtracts) business minutes. */
    public Instant plusBusinessMinutes(Instant start, long minutes) {
        if (minutes < 0) {
            return minusBusinessMinutes(start, -minutes);
        }
        ZonedDateTime t = normaliseForward(start.atZone(zone));
        long remaining = minutes;
        while (true) {
            ZonedDateTime close = t.toLocalDate().atTime(CLOSE).atZone(zone);
            long available = Duration.between(t, close).toMinutes();
            if (remaining <= available) {
                return t.plusMinutes(remaining).toInstant();
            }
            remaining -= available;
            t = nextOpen(t.toLocalDate().plusDays(1));
        }
    }

    private Instant minusBusinessMinutes(Instant start, long minutes) {
        ZonedDateTime t = normaliseBackward(start.atZone(zone));
        long remaining = minutes;
        while (true) {
            ZonedDateTime open = t.toLocalDate().atTime(OPEN).atZone(zone);
            long available = Duration.between(open, t).toMinutes();
            if (remaining <= available) {
                return t.minusMinutes(remaining).toInstant();
            }
            remaining -= available;
            t = previousClose(t.toLocalDate().minusDays(1));
        }
    }

    /** Business minutes from {@code from} to {@code to}; negative when {@code to} is before {@code from}. */
    public long businessMinutesBetween(Instant from, Instant to) {
        if (to.isBefore(from)) {
            return -businessMinutesBetween(to, from);
        }
        ZonedDateTime a = from.atZone(zone);
        ZonedDateTime b = to.atZone(zone);
        long total = 0;
        for (LocalDate day = a.toLocalDate(); !day.isAfter(b.toLocalDate()); day = day.plusDays(1)) {
            if (!isWorkday(day)) {
                continue;
            }
            ZonedDateTime open = day.atTime(OPEN).atZone(zone);
            ZonedDateTime close = day.atTime(CLOSE).atZone(zone);
            ZonedDateTime s = a.isAfter(open) ? a : open;
            ZonedDateTime e = b.isBefore(close) ? b : close;
            if (e.isAfter(s)) {
                total += Duration.between(s, e).toMinutes();
            }
        }
        return total;
    }

    private ZonedDateTime normaliseForward(ZonedDateTime t) {
        LocalDate day = t.toLocalDate();
        if (isWorkday(day)) {
            LocalTime time = t.toLocalTime();
            if (time.isBefore(OPEN)) {
                return day.atTime(OPEN).atZone(zone);
            }
            if (time.isBefore(CLOSE)) {
                return t;
            }
            if (time.equals(CLOSE)) {
                return t;
            }
        }
        return nextOpen(day.plusDays(1));
    }

    private ZonedDateTime normaliseBackward(ZonedDateTime t) {
        LocalDate day = t.toLocalDate();
        if (isWorkday(day)) {
            LocalTime time = t.toLocalTime();
            if (time.isAfter(CLOSE)) {
                return day.atTime(CLOSE).atZone(zone);
            }
            if (!time.isBefore(OPEN)) {
                return t;
            }
        }
        return previousClose(day.minusDays(1));
    }

    private ZonedDateTime nextOpen(LocalDate from) {
        LocalDate day = from;
        while (!isWorkday(day)) {
            day = day.plusDays(1);
        }
        return day.atTime(OPEN).atZone(zone);
    }

    private ZonedDateTime previousClose(LocalDate from) {
        LocalDate day = from;
        while (!isWorkday(day)) {
            day = day.minusDays(1);
        }
        return day.atTime(CLOSE).atZone(zone);
    }
}
