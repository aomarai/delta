package com.aomarai.delta.client.ui.shell;

/**
 * The ADR-24 flight grant/restore bookkeeping (#165 UI3d): the saved
 * pre-entry ability state and the granted flag, PURE (no MC types) so
 * the regression "exiting builder mode restores the pre-entry flight
 * state" is unit-testable without bootstrapping Minecraft. The
 * game-facing layer ({@code EditorShellScreen}) reads the live values
 * from the player's {@code Abilities}, hands them to {@link #grant} on
 * entry, and re-applies {@link #mayfly()}/{@link #flying()}/
 * {@link #flySpeed()} when {@link #restore} returns true.
 *
 * <p>ADR-24 semantics preserved exactly: granting is idempotent (a
 * second grant while already granted changes nothing — the editor and
 * builder entry share one grant), restore without a grant is a no-op,
 * and leaving the mode restores the PRIOR values byte-for-byte so
 * creative play outside the shell is untouched. {@code flySpeed} joins
 * the saved state with #165: the builder surface adjusts flight speed
 * (§32.8 "flight speed"), and the mode exit must put the pre-entry
 * speed back even if the editor path never touched it.
 */
public final class FlightGrant {

    private boolean granted;
    private boolean prevMayfly;
    private boolean prevFlying;
    private float prevFlySpeed;

    /**
     * Save the current ability values and mark the grant taken.
     *
     * @return true when the grant was taken, false when one was
     *     already active (the caller must NOT overwrite the saved
     *     state — it belongs to the FIRST entry)
     */
    public boolean grant(boolean mayfly, boolean flying, float flySpeed) {
        if (granted) {
            return false;
        }
        prevMayfly = mayfly;
        prevFlying = flying;
        prevFlySpeed = flySpeed;
        granted = true;
        return true;
    }

    /**
     * Release the grant.
     *
     * @return true when a grant was active — the caller re-applies
     *     {@link #mayfly()}, {@link #flying()} and {@link #flySpeed()}
     *     to the player; false when nothing was granted (no-op)
     */
    public boolean restore() {
        if (!granted) {
            return false;
        }
        granted = false;
        return true;
    }

    public boolean granted() {
        return granted;
    }

    /** The saved pre-entry mayfly (valid after a grant, before restore). */
    public boolean mayfly() {
        return prevMayfly;
    }

    /** The saved pre-entry flying flag. */
    public boolean flying() {
        return prevFlying;
    }

    /** The saved pre-entry flying speed. */
    public float flySpeed() {
        return prevFlySpeed;
    }
}
