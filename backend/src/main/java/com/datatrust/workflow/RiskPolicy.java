package com.datatrust.workflow;

/**
 * Risk of an approval request: ACCESS to RESTRICTED = HIGH, CONFIDENTIAL = MEDIUM, otherwise LOW;
 * SCHEMA_CHANGE with 5 or more downstream assets = HIGH, otherwise MEDIUM; CERTIFICATION = MEDIUM.
 */
public final class RiskPolicy {

    private RiskPolicy() {
    }

    public static String risk(String type, String classification, int downstreamAssets) {
        return switch (type) {
            case "ACCESS" -> switch (classification == null ? "" : classification) {
                case "RESTRICTED" -> "HIGH";
                case "CONFIDENTIAL" -> "MEDIUM";
                default -> "LOW";
            };
            case "SCHEMA_CHANGE" -> downstreamAssets >= 5 ? "HIGH" : "MEDIUM";
            case "CERTIFICATION" -> "MEDIUM";
            default -> throw new IllegalArgumentException("Unknown request type " + type);
        };
    }
}
