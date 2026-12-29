package com.datatrust.issues;

import com.datatrust.common.time.BusinessCalendar;
import java.time.Instant;

/**
 * SLA by severity in business time (design section 4): CRITICAL 4 business hours, MEDIUM 3 business days,
 * LOW 10 business days. {@code slaText}: past → "Past by N h|d"; open → "N h left" (less than one business day)
 * or "N days left". State PAST, DUE (less than one business day left) or OK.
 */
public final class SlaPolicy {

    public record SlaInfo(String state, String text) {
    }

    private final BusinessCalendar calendar;

    public SlaPolicy(BusinessCalendar calendar) {
        this.calendar = calendar;
    }

    public static long businessMinutes(String severity) {
        return switch (severity) {
            case "CRITICAL" -> 4 * 60;
            case "MEDIUM" -> 3 * BusinessCalendar.MINUTES_PER_DAY;
            case "LOW" -> 10 * BusinessCalendar.MINUTES_PER_DAY;
            default -> throw new IllegalArgumentException("Unknown severity " + severity);
        };
    }

    public Instant dueAt(Instant createdAt, String severity) {
        return calendar.plusBusinessMinutes(createdAt, businessMinutes(severity));
    }

    public SlaInfo describe(Instant dueAt, Instant now, Instant resolvedAt, boolean closed) {
        if (dueAt == null) {
            return new SlaInfo("OK", null);
        }
        if (closed) {
            boolean met = resolvedAt == null || !resolvedAt.isAfter(dueAt);
            return new SlaInfo(met ? "OK" : "PAST", met ? "Met" : "Missed");
        }
        long day = BusinessCalendar.MINUTES_PER_DAY;
        if (now.isAfter(dueAt)) {
            long late = calendar.businessMinutesBetween(dueAt, now);
            if (late < day) {
                return new SlaInfo("PAST", "Past by " + Math.max(1, Math.round(late / 60.0)) + " h");
            }
            return new SlaInfo("PAST", "Past by " + Math.max(1, Math.round((double) late / day)) + " d");
        }
        long left = calendar.businessMinutesBetween(now, dueAt);
        if (left < day) {
            long hours = Math.max(1, Math.round(left / 60.0));
            return new SlaInfo("DUE", hours + " h left");
        }
        long days = (long) Math.ceil((double) left / day);
        return new SlaInfo("OK", days + (days == 1 ? " day left" : " days left"));
    }
}
