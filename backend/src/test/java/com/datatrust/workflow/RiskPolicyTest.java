package com.datatrust.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RiskPolicyTest {

    @ParameterizedTest
    @CsvSource({
        "ACCESS, RESTRICTED, 0, HIGH",
        "ACCESS, CONFIDENTIAL, 0, MEDIUM",
        "ACCESS, INTERNAL, 9, LOW",
        "ACCESS, PUBLIC, 0, LOW",
        "SCHEMA_CHANGE, INTERNAL, 6, HIGH",
        "SCHEMA_CHANGE, INTERNAL, 5, HIGH",
        "SCHEMA_CHANGE, INTERNAL, 4, MEDIUM",
        "CERTIFICATION, RESTRICTED, 9, MEDIUM"
    })
    void risk(String type, String classification, int downstream, String expected) {
        assertThat(RiskPolicy.risk(type, classification, downstream)).isEqualTo(expected);
    }

    @org.junit.jupiter.api.Test
    void unknownType() {
        assertThatThrownBy(() -> RiskPolicy.risk("OTHER", "PUBLIC", 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
