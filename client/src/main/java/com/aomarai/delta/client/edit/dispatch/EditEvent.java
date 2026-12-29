package com.aomarai.delta.client.edit.dispatch;

/**
 * One input event entering the dispatch chain. Immutable; handlers never
 * mutate it. Coordinates are GUI pixels; {@code deltaX}/{@code deltaY}
 * carry scroll or drag deltas; {@code keyCode} is the GLFW key for
 * {@link Kind#KEY} events (0 otherwise).
 */
public record EditEvent(Kind kind, int button, double x, double y,
        double deltaX, double deltaY, int keyCode, int modifiers) {

    public enum Kind { CLICK, RELEASE, SCROLL, KEY }

    public static EditEvent click(int button, double x, double y, int modifiers) {
        return new EditEvent(Kind.CLICK, button, x, y, 0.0, 0.0, 0, modifiers);
    }

    public static EditEvent release(int button, double x, double y, int modifiers) {
        return new EditEvent(Kind.RELEASE, button, x, y, 0.0, 0.0, 0, modifiers);
    }

    public static EditEvent scroll(double x, double y, double deltaX, double deltaY) {
        return new EditEvent(Kind.SCROLL, -1, x, y, deltaX, deltaY, 0, 0);
    }

    public static EditEvent key(int keyCode, int modifiers) {
        return new EditEvent(Kind.KEY, -1, 0.0, 0.0, 0.0, 0.0, keyCode, modifiers);
    }

    /** Shift modifier bit (matches {@code Keybind.MOD_SHIFT}). */
    public boolean shiftHeld() {
        return (modifiers & 0x1) != 0;
    }

    /** Ctrl modifier bit (matches {@code Keybind.MOD_CONTROL}). */
    public boolean ctrlHeld() {
        return (modifiers & 0x2) != 0;
    }
}
