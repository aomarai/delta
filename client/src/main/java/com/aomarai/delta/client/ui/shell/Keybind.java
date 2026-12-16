package com.aomarai.delta.client.ui.shell;

import java.util.List;

/**
 * One keybind: action id → GLFW key code + modifier (§32.11 "every
 * binding is remappable"). Pure data — the modifier is the NeoForge
 * {@code KeyModifier} NAME (a string) so the wire format and the pure
 * layer stay platform-agnostic; the game-facing layer expands it to
 * {@code KeyMapping}s (vanilla controls screen, macOS Cmd mapping) and
 * to {@link KeybindRouter}-style bitmask registrations via
 * {@link #routerMasks()}.
 *
 * <p>Key identity in the router is (keyCode, modifiers) — see
 * {@code KeybindRouter.keyOf}; {@link #routerMasks()} enumerates the
 * masks one logical binding covers.
 */
public record Keybind(String action, int keyCode, String modifier) {

    /** GLFW 3 modifier bit values (org.lwjgl.glfw is NOT on the client
     * classpath — ToolkitKeybinds convention: hardcode, values are
     * GLFW-3-stable). */
    public static final int MOD_NONE = 0;
    public static final int MOD_SHIFT = 0x1;
    public static final int MOD_CONTROL = 0x2;
    public static final int MOD_ALT = 0x4;
    public static final int MOD_SUPER = 0x8;

    public static final String MOD_NONE_NAME = "NONE";
    public static final String MOD_SHIFT_NAME = "SHIFT";
    public static final String MOD_CONTROL_NAME = "CONTROL";
    /** Ctrl on Windows/Linux, Cmd on macOS (§32.11 "macOS Ctrl→Cmd"). */
    public static final String MOD_CONTROL_OR_COMMAND_NAME = "CONTROL_OR_COMMAND";
    public static final String MOD_ALT_NAME = "ALT";

    public Keybind {
        if (action == null || action.isEmpty()) {
            throw new IllegalArgumentException("action");
        }
        if (keyCode < 0) {
            throw new IllegalArgumentException("keyCode must be >= 0");
        }
        if (!isModifierName(modifier)) {
            throw new IllegalArgumentException("unknown modifier '" + modifier + "'");
        }
    }

    public static boolean isModifierName(String name) {
        return MOD_NONE_NAME.equals(name)
                || MOD_SHIFT_NAME.equals(name)
                || MOD_CONTROL_NAME.equals(name)
                || MOD_CONTROL_OR_COMMAND_NAME.equals(name)
                || MOD_ALT_NAME.equals(name);
    }

    /** The GLFW modifier bit this binding's modifier name denotes. */
    public int modifierBit() {
        return switch (modifier) {
            case MOD_SHIFT_NAME -> MOD_SHIFT;
            case MOD_CONTROL_NAME -> MOD_CONTROL;
            case MOD_ALT_NAME -> MOD_ALT;
            case MOD_CONTROL_OR_COMMAND_NAME -> MOD_CONTROL | MOD_SUPER;
            default -> MOD_NONE;
        };
    }

    /**
     * The individual router masks one logical binding covers: a plain
     * mask is itself; CONTROL_OR_COMMAND expands to BOTH platform bits
     * (Ctrl on Windows/Linux, Cmd on macOS) so dispatch matches on
     * either without the pure layer knowing the OS.
     */
    public List<Integer> routerMasks() {
        if (MOD_CONTROL_OR_COMMAND_NAME.equals(modifier)) {
            return List.of(MOD_CONTROL, MOD_SUPER);
        }
        return List.of(modifierBit());
    }
}
