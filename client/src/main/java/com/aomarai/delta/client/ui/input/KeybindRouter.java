package com.aomarai.delta.client.ui.input;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The central keybind router (§32.15 "a central router prevents one
 * action triggering two keybinds"). One registry, one dispatch: a key
 * press is matched against the registered bindings and resolves to at
 * most ONE action, no matter how many components listen.
 *
 * <p>Two registration rules keep the guarantee honest:
 *
 * <ul>
 *   <li>one key + modifiers → exactly one action: binding a key that is
 *       already taken is rejected (the caller learns, the user never
 *       gets two actions from one press);</li>
 *   <li>one action → many keys is allowed, but dispatch still returns
 *       the action once per press.</li>
 * </ul>
 *
 * <p>Pure and headless-testable; text-field priority is layered on top
 * via {@link InputRules#typingGoesToFocusedField} — when a field holds
 * focus, the screen asks the field first and the router only sees the
 * keys that were not consumed as text.
 */
public final class KeybindRouter {

    /** One registered binding: key code + modifier mask → action. */
    public record Binding(String actionId, int keyCode, int modifiers) {}

    private final Map<Integer, Binding> byKey = new LinkedHashMap<>();
    private final List<Binding> bindings = new ArrayList<>();

    /**
     * Register {@code actionId} under {@code keyCode + modifiers}.
     * Returns false — leaving the existing binding untouched — when the
     * key is already taken by another action. Re-registering the same
     * action under the same key is idempotent success.
     */
    public boolean register(String actionId, int keyCode, int modifiers) {
        if (actionId == null || actionId.isEmpty()) {
            throw new IllegalArgumentException("actionId");
        }
        Binding existing = byKey.get(keyOf(keyCode, modifiers));
        if (existing != null) {
            return existing.actionId().equals(actionId);
        }
        Binding b = new Binding(actionId, keyCode, modifiers);
        byKey.put(keyOf(keyCode, modifiers), b);
        bindings.add(b);
        return true;
    }

    /** The action bound to this press, or empty. Never two actions. */
    public Optional<String> dispatch(int keyCode, int modifiers) {
        Binding b = byKey.get(keyOf(keyCode, modifiers));
        return b == null ? Optional.empty() : Optional.of(b.actionId());
    }

    /** Registered bindings in registration order (spike introspection). */
    public List<Binding> bindings() {
        return List.copyOf(bindings);
    }

    /** How many actions are bound to {@code actionId} (multi-key actions). */
    public int bindingCountFor(String actionId) {
        int n = 0;
        for (Binding b : bindings) {
            if (b.actionId().equals(actionId)) {
                n++;
            }
        }
        return n;
    }

    private static int keyOf(int keyCode, int modifiers) {
        return (keyCode << 8) | (modifiers & 0xFF);
    }
}
