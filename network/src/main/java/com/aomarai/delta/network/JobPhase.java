package com.aomarai.delta.network;

/**
 * The observable stages of a running job (§31.14's progress phase, #170
 * UI4 follow-up): what the job is doing while the throttled
 * {@link S2CProgress} ticks report its counts.
 *
 * <p>§31.14 lists four phases — waiting for chunks, applying, lighting,
 * finalizing. Delta's job loop has no lighting stage of its own: light
 * updates ride vanilla's inline block-change notifications inside the
 * apply step, so the wire enum carries the three stages the job actually
 * runs rather than dead surface (CL-9 precedent, CL-13).
 *
 * <p>The wire carries the {@link #ordinal()} — ordinals are append-only
 * and client and server ship in lockstep in one jar (§6.1).
 */
public enum JobPhase {
    /** Queued before its first unit, or parked on an async chunk load/generate (#69). */
    WAITING_FOR_CHUNKS,
    /** Applying whole sections within the tick budget (#47, §4.2). */
    APPLYING,
    /** The terminal tail: flush, history, audit, digest and the final reply. */
    FINALIZING
}
