package org.klkt.klktaccouting.exception;

/** A business rejection that rolls back the service transaction. */
public final class CommerceProblem extends RuntimeException {
    public enum Reason { INVALID, CONFLICT, FORBIDDEN, MISSING, UNAVAILABLE, DUPLICATE_FILE }
    private final Reason reason;

    public CommerceProblem(Reason reason,String message) {
        super(message);
        this.reason=reason;
    }

    public Reason reason() {
        return reason;
    }
}
