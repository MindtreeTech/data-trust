package com.datatrust.quality;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Server-side masking of failure samples: at most 20 rows; any column classified personal is replaced by
 * {@code "***"} regardless of what the engine sent (personal data values are never stored or returned).
 */
@Component
public class MaskingService {

    public static final int MAX_ROWS = 20;
    public static final String MASK = "***";

    public List<Map<String, Object>> mask(List<Map<String, Object>> rows, Collection<String> personalColumns) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Set<String> personal = personalColumns.stream().map(c -> c.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows.subList(0, Math.min(MAX_ROWS, rows.size()))) {
            if (row == null) {
                continue;
            }
            Map<String, Object> masked = new LinkedHashMap<>();
            row.forEach((k, v) -> masked.put(k, k != null && personal.contains(k.toLowerCase(Locale.ROOT)) && v != null
                    ? MASK : v));
            out.add(masked);
        }
        return out;
    }
}
