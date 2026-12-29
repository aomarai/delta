package com.aomarai.delta.core;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * Editor views (M15, #287): named camera presets. A {@link View} is a
 * position + orientation; {@link ViewManager} stores and restores them.
 */
@NullMarked
public final class View {

    public record ViewData(String name, double x, double y, double z, float yaw, float pitch) {}

    /** Store of named views. */
    public static final class ViewManager {
        private final List<ViewData> views = new ArrayList<>();

        public void save(ViewData view) {
            views.removeIf(v -> v.name().equals(view.name()));
            views.add(view);
        }

        public java.util.Optional<ViewData> get(String name) {
            return views.stream().filter(v -> v.name().equals(name)).findFirst();
        }

        public List<ViewData> all() {
            return List.copyOf(views);
        }

        public void remove(String name) {
            views.removeIf(v -> v.name().equals(name));
        }
    }
}
