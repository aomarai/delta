package com.aomarai.delta.client.ui.palette;

/**
 * Palette limits (M11, #231): recents and favorites caps and the
 * results-view cap, from config rather than hardcoded. Defaults
 * match the §32.7/§33.13 values.
 */
public record PaletteSettings(int recentsCap, int favoritesCap, int resultsLimit) {

    public static final PaletteSettings DEFAULT = new PaletteSettings(24, 64, 200);

    public PaletteSettings {
        if (recentsCap < 0 || favoritesCap < 0 || resultsLimit < 1) {
            throw new IllegalArgumentException("caps must be >= 0, resultsLimit >= 1");
        }
    }
}
