package com.aomarai.delta.client.ui.shell;

import com.aomarai.delta.client.ui.dock.DockNode;
import com.aomarai.delta.client.ui.tokens.ThemeStore;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The persisted editor-shell configuration (§32.16 "client preferences
 * (panels, tool settings, theme, keybinds) stored as versioned JSON in
 * the client config directory"): theme name, UI settings (including
 * the quick menu invocation mode, #164, the builder auto-creative
 * entry, #165, the onboarding state, #166, and help mode, #167), the
 * active preset, the
 * dock tree (nullable — an empty dock is legitimate: every panel
 * detached to floaters), the floaters list, keybind overrides (§32.11
 * storage is overrides-only) and the onboarding state (§32.9).
 *
 * <p>Pure immutable data with canonical validation (IllegalArgumentException
 * on violation); {@link ShellConfigCodec} turns violations into the
 * §32.15 fallback-to-defaults path, {@link ShellStore} owns the file
 * semantics. {@code defaults()} is the first-run config: dark theme,
 * Build preset, 100% text scale, expanded rail, unpinned hints, HUD
 * on, quick menu on hold.
 */
public record ShellConfig(String theme, boolean reduceMotion, int textScalePct,
        boolean railExpanded, boolean hintPinned, boolean hudVisible,
        boolean mouseSwapButtons, String quickMenuMode, boolean builderAutoCreative,
        String preset, DockNode dockRoot, List<FloatingWindow> floaters,
        Map<String, Keybind> keybindOverrides, OnboardingState onboarding,
        boolean helpMode) {

    /** Text scale bounds (§32.13 accessibility: 75%–200%). */
    public static final int MIN_TEXT_SCALE = 75;
    public static final int MAX_TEXT_SCALE = 200;

    /**
     * Wire size cap (§32.16 "size-capped"): a shell config is a handful
     * of small trees — 64 KiB of pretty-printable JSON is generous;
     * beyond it the store refuses to write and treats a file as corrupt.
     */
    public static final int MAX_FILE_BYTES = 64 * 1024;

    /**
     * Quick menu invocation modes (#164 UI3c, §32.3 :4495/:4498-4499 —
     * "hold-to-open interactions always have a toggle alternative").
     */
    public static final String QM_MODE_HOLD = "hold";
    public static final String QM_MODE_TOGGLE = "toggle";
    private static final Set<String> QM_MODES = Set.of(QM_MODE_HOLD, QM_MODE_TOGGLE);

    public ShellConfig {
        if (!ThemeStore.BUNDLED_THEMES.contains(theme)) {
            throw new IllegalArgumentException("unknown theme '" + theme + "'");
        }
        if (textScalePct < MIN_TEXT_SCALE || textScalePct > MAX_TEXT_SCALE) {
            throw new IllegalArgumentException("textScalePct must be 75..200 (§32.13)");
        }
        if (!QM_MODES.contains(quickMenuMode)) {
            throw new IllegalArgumentException(
                    "quickMenuMode must be 'hold' or 'toggle' (§32.3 :4495)");
        }
        if (preset == null || preset.isEmpty()) {
            throw new IllegalArgumentException("preset");
        }
        if (onboarding == null) {
            throw new IllegalArgumentException("onboarding");
        }
        floaters = List.copyOf(floaters);
        keybindOverrides = Map.copyOf(keybindOverrides);
        for (String action : keybindOverrides.keySet()) {
            if (!DefaultKeybinds.table().containsKey(action)) {
                throw new IllegalArgumentException(
                        "keybind override for unknown action '" + action + "'");
            }
        }
    }

    /** The first-run config (§32.16 defaults; §32.4 Build preset). */
    public static ShellConfig defaults() {
        LayoutPresets.Preset preset = LayoutPresets.defaultPreset();
        return new ShellConfig(
                ThemeStore.DEFAULT_THEME,
                false, 100, true, false, true, false, QM_MODE_HOLD, false,
                preset.wire(), LayoutPresets.treeFor(preset), List.of(), Map.of(),
                OnboardingState.fresh(), false);
    }

    /** The same config with layout fields replaced (reset levels build on this). */
    public ShellConfig withDock(DockNode dockRoot, List<FloatingWindow> floaters,
            String preset) {
        return new ShellConfig(theme, reduceMotion, textScalePct, railExpanded,
                hintPinned, hudVisible, mouseSwapButtons, quickMenuMode,
                builderAutoCreative, preset, dockRoot, floaters, keybindOverrides,
                onboarding, helpMode);
    }

    /** The same config with one settings field replaced (settings toggles). */
    public ShellConfig with(boolean reduceMotion, int textScalePct, boolean railExpanded,
            boolean hintPinned, boolean hudVisible, boolean mouseSwapButtons,
            String theme) {
        return new ShellConfig(theme, reduceMotion, textScalePct, railExpanded,
                hintPinned, hudVisible, mouseSwapButtons, quickMenuMode,
                builderAutoCreative, preset, dockRoot, floaters, keybindOverrides,
                onboarding, helpMode);
    }

    /** The same config with the quick menu invocation mode replaced (#164). */
    public ShellConfig withQuickMenuMode(String quickMenuMode) {
        return new ShellConfig(theme, reduceMotion, textScalePct, railExpanded,
                hintPinned, hudVisible, mouseSwapButtons, quickMenuMode,
                builderAutoCreative, preset, dockRoot, floaters, keybindOverrides,
                onboarding, helpMode);
    }

    /** The same config with the keybind overrides replaced (#162 editor). */
    public ShellConfig withKeybinds(Map<String, Keybind> keybindOverrides) {
        return new ShellConfig(theme, reduceMotion, textScalePct, railExpanded,
                hintPinned, hudVisible, mouseSwapButtons, quickMenuMode,
                builderAutoCreative, preset, dockRoot, floaters, keybindOverrides,
                onboarding, helpMode);
    }

    /** The same config with the builder auto-creative entry replaced (#165). */
    public ShellConfig withBuilderAutoCreative(boolean builderAutoCreative) {
        return new ShellConfig(theme, reduceMotion, textScalePct, railExpanded,
                hintPinned, hudVisible, mouseSwapButtons, quickMenuMode,
                builderAutoCreative, preset, dockRoot, floaters, keybindOverrides,
                onboarding, helpMode);
    }

    /** The same config with the onboarding state replaced (#166 editor). */
    public ShellConfig withOnboarding(OnboardingState onboarding) {
        return new ShellConfig(theme, reduceMotion, textScalePct, railExpanded,
                hintPinned, hudVisible, mouseSwapButtons, quickMenuMode,
                builderAutoCreative, preset, dockRoot, floaters, keybindOverrides,
                onboarding, helpMode);
    }

    /** The same config with help mode replaced (#167 UI5b). */
    public ShellConfig withHelpMode(boolean helpMode) {
        return new ShellConfig(theme, reduceMotion, textScalePct, railExpanded,
                hintPinned, hudVisible, mouseSwapButtons, quickMenuMode,
                builderAutoCreative, preset, dockRoot, floaters, keybindOverrides,
                onboarding, helpMode);
    }
}
