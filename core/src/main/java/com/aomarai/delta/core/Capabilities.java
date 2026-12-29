package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Capabilities (M12, #239): the 10 placement toggles — bulldozer,
 * replace mode, force place, no updates, tinker, infinite reach,
 * fast place, angel placement, no clip, phantom. A bitset with
 * named toggles; server-enforced toggles (infinite reach,
 * phantom) require the corresponding permission node.
 */
@NullMarked
public final class Capabilities {

    public static final int BULDOZER = 1;
    public static final int REPLACE_MODE = 2;
    public static final int FORCE_PLACE = 4;
    public static final int NO_UPDATES = 8;
    public static final int TINKER = 16;
    public static final int INFINITE_REACH = 32;
    public static final int FAST_PLACE = 64;
    public static final int ANGEL_PLACEMENT = 128;
    public static final int NO_CLIP = 256;
    public static final int PHANTOM = 512;

    public static final int ALL = BULDOZER | REPLACE_MODE | FORCE_PLACE | NO_UPDATES
            | TINKER | INFINITE_REACH | FAST_PLACE | ANGEL_PLACEMENT | NO_CLIP | PHANTOM;

    private int bits;

    public Capabilities() {}

    public Capabilities(int bits) {
        this.bits = bits & ALL;
    }

    public boolean has(int capability) {
        return (bits & capability) != 0;
    }

    public void enable(int capability) {
        bits |= capability & ALL;
    }

    public void disable(int capability) {
        bits &= ~(capability & ALL);
    }

    public int bits() {
        return bits;
    }

    /** Server enforcement: infinite reach and phantom need op admission. */
    public static boolean requiresAdmission(int capability) {
        return capability == INFINITE_REACH || capability == PHANTOM;
    }

    /** The capability name for display. */
    public static String name(int capability) {
        return switch (capability) {
            case BULDOZER -> "bulldozer";
            case REPLACE_MODE -> "replace_mode";
            case FORCE_PLACE -> "force_place";
            case NO_UPDATES -> "no_updates";
            case TINKER -> "tinker";
            case INFINITE_REACH -> "infinite_reach";
            case FAST_PLACE -> "fast_place";
            case ANGEL_PLACEMENT -> "angel_placement";
            case NO_CLIP -> "no_clip";
            case PHANTOM -> "phantom";
            default -> "unknown";
        };
    }
}
