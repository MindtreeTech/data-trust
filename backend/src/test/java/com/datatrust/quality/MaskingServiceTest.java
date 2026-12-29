package com.datatrust.quality;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MaskingServiceTest {

    final MaskingService masking = new MaskingService();

    @Test
    void masksPersonalColumnsCaseInsensitively() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("vendor_id", "V-1");
        row.put("Contact_Email", "someone@example.com");
        row.put("tax_id", "51 824 753 556");
        var out = masking.mask(List.of(row), List.of("contact_email"));
        assertThat(out).singleElement().satisfies(r -> {
            assertThat(r.get("Contact_Email")).isEqualTo("***");
            assertThat(r.get("vendor_id")).isEqualTo("V-1");
            assertThat(r.get("tax_id")).isEqualTo("51 824 753 556");
        });
        assertThat(row.get("Contact_Email")).as("input not modified").isEqualTo("someone@example.com");
    }

    @Test
    void keepsAtMostTwentyRows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 35; i++) {
            Map<String, Object> r = new HashMap<>();
            r.put("n", i);
            rows.add(r);
        }
        assertThat(masking.mask(rows, List.of())).hasSize(MaskingService.MAX_ROWS);
    }

    @Test
    void emptyOrMissingSamples() {
        assertThat(masking.mask(null, List.of("x"))).isEmpty();
        assertThat(masking.mask(List.of(), List.of("x"))).isEmpty();
    }

    @Test
    void alreadyMaskedOrNullValuesStaySafe() {
        Map<String, Object> row = new HashMap<>();
        row.put("email", null);
        row.put("phone", "***");
        var out = masking.mask(List.of(row), List.of("email", "phone"));
        assertThat(out.get(0).get("email")).isNull();
        assertThat(out.get(0).get("phone")).isEqualTo("***");
    }
}
