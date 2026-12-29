package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Capability behavior decisions (M15, #281): pure decision logic for the
 * placement-intercepting capabilities, kept in core so the client and
 * server decide identically. The server re-checks admission-gated
 * capabilities before applying anything (hard rule 4).
 */
@NullMarked
public final class SpecialPlace {

    public enum Action {
        NORMAL,
        REPLACE,
        FORCE,
        NO_UPDATES
    }

    /** Decide the placement action from the capability bitset. */
    public static Action decide(Capabilities capabilities) {
        if (capabilities.has(Capabilities.NO_UPDATES)) {
            return Action.NO_UPDATES;
        }
        if (capabilities.has(Capabilities.FORCE_PLACE)) {
            return Action.FORCE;
        }
        if (capabilities.has(Capabilities.REPLACE_MODE)) {
            return Action.REPLACE;
        }
        return Action.NORMAL;
    }
}
