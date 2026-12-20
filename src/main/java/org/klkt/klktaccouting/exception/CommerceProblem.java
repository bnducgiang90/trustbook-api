package org.klkt.klktaccouting.exception;

/** A business rejection that rolls back the service transaction. */
public final class CommerceProblem extends RuntimeException {
    public enum Reason { INVALID, CONFLICT, FORBIDDEN, MISSING, UNAVAILABLE, DUPLICATE_FILE }
    private final Reason reason;
    private final String code;

    public CommerceProblem(Reason reason,String message) {
        this(reason, null, message);
    }

    public CommerceProblem(Reason reason,String code,String message) {
        super(message);
        this.reason=reason;
        this.code=code;
    }

    public Reason reason() {
        return reason;
    }

    public String code() {
        return code;
    }
}
