package com.datatrust.quality;

import java.util.EnumMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code dt.quality.weights.*} overrides the default dimension weights. */
@ConfigurationProperties("dt.quality")
public record QualityProperties(Map<String, Integer> weights) {

    public Map<Dimension, Integer> effectiveWeights() {
        Map<Dimension, Integer> out = new EnumMap<>(Dimension.class);
        for (Dimension d : Dimension.values()) {
            Integer w = null;
            if (weights != null) {
                w = weights.get(d.name());
                if (w == null) {
                    w = weights.get(d.column());
                }
            }
            out.put(d, w == null ? d.defaultWeight() : w);
        }
        return out;
    }
}
