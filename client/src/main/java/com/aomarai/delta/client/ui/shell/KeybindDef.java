package com.aomarai.delta.client.ui.shell;

/**
 * One keybind definition (M11, #230): the action id, its default
 * binding, and the description translation key. Defaults live in
 * code; user remaps are overrides only ({@link KeybindCodec}).
 */
public record KeybindDef(String id, Keybind defaultBind, String descriptionKey) {
    public KeybindDef {
        if (id == null || id.isEmpty()) {
            throw new IllegalArgumentException("id");
        }
        if (defaultBind == null) {
            throw new IllegalArgumentException("defaultBind");
        }
    }
}
