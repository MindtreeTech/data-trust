package com.datatrust.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.datatrust.workflow.ApprovalStateMachine.Action;
import com.datatrust.workflow.ApprovalStateMachine.Status;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ApprovalStateMachineTest {

    @ParameterizedTest
    @CsvSource({
        "PENDING, APPROVE, APPROVED",
        "PENDING, REJECT, REJECTED",
        "PENDING, REQUEST_INFO, INFO_REQUESTED",
        "INFO_REQUESTED, RESUBMIT, PENDING"
    })
    void validTransitions(Status from, Action action, Status to) {
        assertThat(ApprovalStateMachine.next(from, action)).contains(to);
    }

    @ParameterizedTest
    @CsvSource({
        "PENDING, RESUBMIT",
        "APPROVED, APPROVE", "APPROVED, REJECT", "APPROVED, REQUEST_INFO", "APPROVED, RESUBMIT",
        "REJECTED, APPROVE", "REJECTED, REJECT", "REJECTED, REQUEST_INFO", "REJECTED, RESUBMIT",
        "INFO_REQUESTED, APPROVE", "INFO_REQUESTED, REJECT", "INFO_REQUESTED, REQUEST_INFO"
    })
    void invalidTransitions(Status from, Action action) {
        assertThat(ApprovalStateMachine.next(from, action)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"APPROVED, true", "REJECTED, true", "PENDING, false", "INFO_REQUESTED, false"})
    void terminalStates(Status s, boolean terminal) {
        assertThat(ApprovalStateMachine.isTerminal(s)).isEqualTo(terminal);
    }
}
