package com.aomarai.delta.core;

/**
 * Typed exception carrying a protocol error code (§22.6). Never swallowed
 * (§hard rule 8): every unit of work has a failure path that releases
 * resources (tickets, buffers, queue entries). No generic catch.
 */
public final class DeltaException extends RuntimeException {

    private final ErrorCode code;

    public DeltaException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    /** The protocol error code associated with this failure. */
    public ErrorCode code() {
        return code;
    }
}
