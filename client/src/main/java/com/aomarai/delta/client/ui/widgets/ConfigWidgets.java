package com.aomarai.delta.client.ui.widgets;

import java.util.ArrayList;
import java.util.List;

/**
 * Config widget descriptors (M15, #287): a pure model of the config
 * editor's widgets (slider, toggle, text field, dropdown) on top of
 * {@code SharedUtils.ConfigWidgets}. No network contact anywhere —
 * config edits are local until explicitly saved.
 */
public final class ConfigWidgets {

    /** A widget descriptor: kind, key, current value. */
    public record Widget(String kind, String key, String value) {}

    private final List<Widget> widgets = new ArrayList<>();

    public void addSlider(String key, String value) {
        widgets.add(new Widget("slider", key, value));
    }

    public void addToggle(String key, boolean value) {
        widgets.add(new Widget("toggle", key, Boolean.toString(value)));
    }

    public void addText(String key, String value) {
        widgets.add(new Widget("text", key, value));
    }

    public void addDropdown(String key, String value) {
        widgets.add(new Widget("dropdown", key, value));
    }

    public List<Widget> widgets() {
        return List.copyOf(widgets);
    }

    public int size() {
        return widgets.size();
    }
}
