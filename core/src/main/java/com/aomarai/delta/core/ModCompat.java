package com.aomarai.delta.core;

import java.util.Set;
import org.jspecify.annotations.NullMarked;

/**
 * Local mod-presence detection (M15, #288): presence is detected from
 * the local mod list only — never by contacting a remote server.
 * Known distance-rendering/render mods: Distant Horizons, Sodium,
 * Iris, ReplayMod. The ReplayMod exclusion gate disables editor
 * overlays while ReplayMod is present (its replay state is read-only).
 */
@NullMarked
public final class ModCompat {

    /** Known mod ids. */
    public static final String DISTANT_HORIZONS = "distant_horizons";
    public static final String SODIUM = "sodium";
    public static final String IRIS = "iris";
    public static final String REPLAY_MOD = "replaymod";

    /** Local-only presence set. */
    public static final class ModPresence {
        private final Set<String> present;

        public ModPresence(Set<String> present) {
            this.present = Set.copyOf(present);
        }

        public boolean has(String modId) {
            return present.contains(modId);
        }

        /** Any distance-rendering mod present (LOD territory exists). */
        public boolean hasLodMod() {
            return has(DISTANT_HORIZONS);
        }

        /** ReplayMod exclusion gate: overlays disabled while present. */
        public boolean overlaysEnabled() {
            return !has(REPLAY_MOD);
        }
    }
}
