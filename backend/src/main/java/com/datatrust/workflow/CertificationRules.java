package com.datatrust.workflow;

import java.util.List;

/**
 * Certification rules (design section 4): named owner, description, classification, lineage, active critical
 * checks, 30-day quality score at least 90, and no open critical issues.
 */
public final class CertificationRules {

    public static final double MIN_SCORE_30D = 90.0;

    public record Facts(String ownerId, String description, String classification, boolean hasLineage,
            int activeCriticalChecks, Double score30d, long openCriticalIssues) {
    }

    public record Check(String name, boolean ok, String detail) {
    }

    private CertificationRules() {
    }

    public static List<Check> evaluate(Facts f) {
        return List.of(
                new Check("Named owner", notBlank(f.ownerId()), f.ownerId()),
                new Check("Description", notBlank(f.description()), null),
                new Check("Classification", notBlank(f.classification()), f.classification()),
                new Check("Lineage", f.hasLineage(), null),
                new Check("Active critical checks", f.activeCriticalChecks() > 0, f.activeCriticalChecks() + " active"),
                new Check("30-day score ≥ 90", f.score30d() != null && f.score30d() >= MIN_SCORE_30D,
                        f.score30d() == null ? "no score" : fmt(f.score30d())),
                new Check("No open critical issues", f.openCriticalIssues() == 0, f.openCriticalIssues() + " open"));
    }

    static String fmt(double v) {
        double r = Math.round(v * 10.0) / 10.0;
        return r == Math.rint(r) ? String.valueOf((long) r) : String.valueOf(r);
    }

    public static List<String> unmet(List<Check> checks) {
        return checks.stream().filter(c -> !c.ok()).map(Check::name).toList();
    }

    /** Human-readable reasons for each unmet rule, e.g. "30-day score is 86, needs at least 90". */
    public static List<String> unmetMessages(List<Check> checks) {
        return checks.stream().filter(c -> !c.ok()).map(CertificationRules::message).toList();
    }

    static String message(Check c) {
        return switch (c.name()) {
            case "Named owner" -> "The dataset has no named owner";
            case "Description" -> "The dataset has no description";
            case "Classification" -> "The dataset has no classification";
            case "Lineage" -> "No lineage is recorded for the dataset";
            case "Active critical checks" -> "The dataset has no active critical checks";
            case "No open critical issues" -> c.detail().replace(" open", "") + " open critical issue(s) must be resolved first";
            default -> c.detail() == null || "no score".equals(c.detail()) ? "There is no 30-day score yet, needs at least 90"
                    : "30-day score is " + c.detail() + ", needs at least 90";
        };
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
