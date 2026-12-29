package com.datatrust.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.datatrust.workflow.CertificationRules.Facts;
import org.junit.jupiter.api.Test;

class CertificationRulesTest {

    static Facts good() {
        return new Facts("p-owner", "Spend by invoice line", "CONFIDENTIAL", true, 2, 93.4, 0);
    }

    @Test
    void allRulesMet() {
        var checks = CertificationRules.evaluate(good());
        assertThat(checks).hasSize(7).allMatch(CertificationRules.Check::ok);
        assertThat(CertificationRules.unmet(checks)).isEmpty();
    }

    @Test
    void eachRuleCanFail() {
        assertThat(CertificationRules.unmet(CertificationRules.evaluate(
                new Facts(null, " ", null, false, 0, 89.9, 2))))
                .containsExactly("Named owner", "Description", "Classification", "Lineage", "Active critical checks",
                        "30-day score ≥ 90", "No open critical issues");
    }

    @Test
    void scoreBoundaryIsInclusive() {
        assertThat(CertificationRules.unmet(CertificationRules.evaluate(
                new Facts("p", "d", "INTERNAL", true, 1, 90.0, 0)))).isEmpty();
        assertThat(CertificationRules.unmet(CertificationRules.evaluate(
                new Facts("p", "d", "INTERNAL", true, 1, null, 0)))).containsExactly("30-day score ≥ 90");
    }

    @Test
    void readableMessagesForUnmetRules() {
        var msgs = CertificationRules.unmetMessages(CertificationRules.evaluate(
                new Facts("p", "d", "INTERNAL", true, 1, 86.0, 1)));
        assertThat(msgs).containsExactly("30-day score is 86, needs at least 90",
                "1 open critical issue(s) must be resolved first");
    }
}
