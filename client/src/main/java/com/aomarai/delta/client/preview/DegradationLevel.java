package com.aomarai.delta.client.preview;

/**
 * Ghost-geometry degradation levels (§5.2): Level 1 full ghost geometry,
 * Level 2 simplified (greedy-merged faces; unlit flat tint — §5.4 v1
 * rendering is unlit by construction), Level 3 outline and bounding box
 * with the count readout only (landed with #105). The configured ceiling
 * (§26.2 {@code preview.quality}: 0 = FULL, 1 = SIMPLIFIED, 2 = OUTLINE)
 * caps the level automatic degradation may use.
 */
public enum DegradationLevel {
    FULL(0),
    SIMPLIFIED(1),
    OUTLINE(2);

    private final int configValue;

    DegradationLevel(int configValue) {
        this.configValue = configValue;
    }

    /** The §26.2 {@code preview.quality} mapping. */
    public int configValue() {
        return configValue;
    }

    /** Config value → level; the config range (0..2) keeps this total. */
    public static DegradationLevel ofConfig(int value) {
        for (DegradationLevel level : values()) {
            if (level.configValue == value) {
                return level;
            }
        }
        throw new IllegalArgumentException("unknown preview.quality: " + value);
    }

    /** One step more degraded; OUTLINE is terminal (§5.2). */
    public DegradationLevel degrade() {
        return switch (this) {
            case FULL -> SIMPLIFIED;
            case SIMPLIFIED, OUTLINE -> OUTLINE;
        };
    }
}
