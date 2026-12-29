package com.datatrust.workflow;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * Explicit approval state machine (FR-7). A transition table rather than Spring Statemachine: the workflow has four
 * states and four events, persists its state in {@code dt.approval_request.status}, and is easy to unit test.
 * <pre>
 *   PENDING        --APPROVE-->      APPROVED
 *   PENDING        --REJECT-->       REJECTED
 *   PENDING        --REQUEST_INFO--> INFO_REQUESTED
 *   INFO_REQUESTED --RESUBMIT-->     PENDING
 * </pre>
 * Any other combination is invalid (HTTP 409).
 */
public final class ApprovalStateMachine {

    public enum Status { PENDING, APPROVED, REJECTED, INFO_REQUESTED }

    public enum Action { APPROVE, REJECT, REQUEST_INFO, RESUBMIT }

    private static final Map<Status, Map<Action, Status>> TABLE = new EnumMap<>(Status.class);

    static {
        Map<Action, Status> pending = new EnumMap<>(Action.class);
        pending.put(Action.APPROVE, Status.APPROVED);
        pending.put(Action.REJECT, Status.REJECTED);
        pending.put(Action.REQUEST_INFO, Status.INFO_REQUESTED);
        TABLE.put(Status.PENDING, pending);
        Map<Action, Status> info = new EnumMap<>(Action.class);
        info.put(Action.RESUBMIT, Status.PENDING);
        TABLE.put(Status.INFO_REQUESTED, info);
        TABLE.put(Status.APPROVED, new EnumMap<>(Action.class));
        TABLE.put(Status.REJECTED, new EnumMap<>(Action.class));
    }

    private ApprovalStateMachine() {
    }

    public static Optional<Status> next(Status from, Action action) {
        return Optional.ofNullable(TABLE.getOrDefault(from, Map.of()).get(action));
    }

    public static boolean isTerminal(Status s) {
        return TABLE.getOrDefault(s, Map.of()).isEmpty();
    }
}
