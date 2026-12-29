package com.aomarai.delta.client.ui.overlay;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

/**
 * The overlay window registry (M11, #229): open-by-default state,
 * dock assignment, and focus order for the 29 window types.
 * Windows open by default per {@link WindowType#openByDefault()};
 * focus brings a window to the front of the draw order.
 */
@NullMarked
public final class WindowRegistry {

    private final Map<WindowType, Boolean> open = new EnumMap<>(WindowType.class);
    private final Map<WindowType, Dock> docks = new EnumMap<>(WindowType.class);
    private final List<WindowType> focusOrder = new ArrayList<>();

    public WindowRegistry() {
        for (WindowType type : WindowType.values()) {
            open.put(type, type.openByDefault());
            docks.put(type, type.dock());
            if (type.openByDefault()) {
                focusOrder.add(type);
            }
        }
    }

    public boolean isOpen(WindowType type) {
        return open.getOrDefault(type, false);
    }

    public void open(WindowType type) {
        open.put(type, true);
        focus(type);
    }

    public void close(WindowType type) {
        open.put(type, false);
        focusOrder.remove(type);
    }

    public void toggle(WindowType type) {
        if (isOpen(type)) {
            close(type);
        } else {
            open(type);
        }
    }

    /** Bring a window to the front of the draw order. */
    public void focus(WindowType type) {
        focusOrder.remove(type);
        if (isOpen(type)) {
            focusOrder.add(type);
        }
    }

    /** The focused window (front of the draw order), or null. */
    public WindowType focused() {
        return focusOrder.isEmpty() ? null : focusOrder.get(focusOrder.size() - 1);
    }

    /** Open windows in draw order (back to front). */
    public List<WindowType> openWindows() {
        return List.copyOf(focusOrder);
    }

    public Dock dockOf(WindowType type) {
        return docks.getOrDefault(type, Dock.FREE);
    }

    public void setDock(WindowType type, Dock dock) {
        docks.put(type, dock);
    }
}
