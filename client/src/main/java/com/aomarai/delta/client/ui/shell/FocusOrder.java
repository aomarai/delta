package com.aomarai.delta.client.ui.shell;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The keyboard focus walk (§32.13 "every panel and control is reachable
 * and operable with the keyboard (Tab order, ...), with visible focus";
 * §32.7 "panels never trap focus; Escape returns focus to the
 * viewport"). Pure: a deterministic Tab order over focusable ids with
 * wrap in both directions; the screen owns the visible focus ring
 * (drawn from the theme's focus token) and maps ids to widgets.
 */
public final class FocusOrder {

    private final List<String> ids = new ArrayList<>();
    private int cursor = -1;

    /** Append a focusable id (registration order = Tab order). */
    public void add(String id) {
        if (id == null || id.isEmpty()) {
            throw new IllegalArgumentException("focus id");
        }
        if (!ids.contains(id)) {
            ids.add(id);
        }
    }

    /** Drop an id (widget gone); the cursor clamps into range. */
    public void remove(String id) {
        if (ids.remove(id) && cursor >= ids.size()) {
            cursor = ids.isEmpty() ? -1 : ids.size() - 1;
        }
    }

    public void clear() {
        ids.clear();
        cursor = -1;
    }

    public List<String> ids() {
        return List.copyOf(ids);
    }

    public int size() {
        return ids.size();
    }

    /** The focused id, or empty when nothing is focused / order is empty. */
    public Optional<String> current() {
        if (cursor < 0 || cursor >= ids.size()) {
            return Optional.empty();
        }
        return Optional.of(ids.get(cursor));
    }

    /** Tab: next focusable, wrapping to the first after the last. */
    public Optional<String> next() {
        if (ids.isEmpty()) {
            return Optional.empty();
        }
        cursor = cursor + 1 >= ids.size() ? 0 : cursor + 1;
        return current();
    }

    /** Shift+Tab: previous focusable, wrapping to the last before the first. */
    public Optional<String> prev() {
        if (ids.isEmpty()) {
            return Optional.empty();
        }
        cursor = cursor - 1 < 0 ? ids.size() - 1 : cursor - 1;
        return current();
    }

    /** Focus a specific id (click-to-focus); empty order → empty result. */
    public Optional<String> focus(String id) {
        int i = ids.indexOf(id);
        if (i < 0) {
            return Optional.empty();
        }
        cursor = i;
        return current();
    }

    /** Whether {@code id} is in the order. */
    public boolean contains(String id) {
        return ids.contains(id);
    }
}
