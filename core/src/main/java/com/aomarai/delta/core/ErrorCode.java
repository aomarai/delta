package com.aomarai.delta.core;

/**
 * Typed protocol error codes (§22.6). Codes are part of the protocol and
 * never change meaning (§hard rule 8): extend with new codes rather than
 * redefining existing ones.
 */
public enum ErrorCode {

    /** Request denied by permissions or policy. */
    E_NOT_PERMITTED,

    /** Size or count exceeded a declared cap, enforced before allocation. */
    E_TOO_LARGE,

    /** Malformed input from a hostile or untrusted source. */
    E_MALFORMED,

    /** Protocol or schema mismatch (§22.6): shows client and server versions. */
    E_VERSION
}
