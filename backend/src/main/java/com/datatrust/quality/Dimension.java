package com.datatrust.quality;

/** Quality dimensions with their default weights (design section 4). */
public enum Dimension {
    COMPLETENESS(25), ACCURACY(30), TIMELINESS(20), UNIQUENESS(15), VALIDITY(10);

    private final int defaultWeight;

    Dimension(int defaultWeight) {
        this.defaultWeight = defaultWeight;
    }

    public int defaultWeight() {
        return defaultWeight;
    }

    public String column() {
        return name().toLowerCase();
    }
}
