package com.aomarai.delta.client.ui.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * §32.15's central-router guarantee: "a central router prevents one
 * action triggering two keybinds" — both directions (one key, one
 * action; one action, many keys) plus the dispatch contract.
 */
class KeybindRouterTest {

    @Test
    void registersAndDispatches() {
        KeybindRouter router = new KeybindRouter();
        assertTrue(router.register("open-editor", 71, 0));
        assertEquals(Optional.of("open-editor"), router.dispatch(71, 0));
    }

    @Test
    void oneKeyCannotBindTwoActions() {
        KeybindRouter router = new KeybindRouter();
        assertTrue(router.register("fill", 71, 0));
        assertFalse(router.register("replace", 71, 0),
                "the second binding is rejected, not queued");
        assertEquals(Optional.of("fill"), router.dispatch(71, 0),
                "one press resolves to exactly one action");
        assertEquals(1, router.bindings().size());
    }

    @Test
    void sameActionSameKeyIsIdempotent() {
        KeybindRouter router = new KeybindRouter();
        assertTrue(router.register("fill", 71, 0));
        assertTrue(router.register("fill", 71, 0), "re-register is a no-op");
        assertEquals(1, router.bindings().size());
    }

    @Test
    void oneActionManyKeysStillFiresOncePerPress() {
        KeybindRouter router = new KeybindRouter();
        assertTrue(router.register("fill", 71, 0));
        assertTrue(router.register("fill", 70, 0));
        assertEquals(2, router.bindingCountFor("fill"));
        assertEquals(Optional.of("fill"), router.dispatch(71, 0));
        assertEquals(Optional.of("fill"), router.dispatch(70, 0));
        // A single press carries ONE key code — dispatch can only ever
        // return the one bound action.
        assertEquals(Optional.of("fill"), router.dispatch(71, 0));
    }

    @Test
    void modifiersDisambiguateKeys() {
        KeybindRouter router = new KeybindRouter();
        assertTrue(router.register("fill", 71, 0));
        assertTrue(router.register("replace", 71, 2), "shift+G is a different binding");
        assertEquals(Optional.of("fill"), router.dispatch(71, 0));
        assertEquals(Optional.of("replace"), router.dispatch(71, 2));
    }

    @Test
    void unknownKeyIsEmpty() {
        assertTrue(new KeybindRouter().dispatch(999, 0).isEmpty());
    }

    @Test
    void textFieldPriorityIsATypingGate() {
        // §32.15 "text fields take priority for typing": while a field
        // holds focus the screen asks it first; the router only sees
        // non-text keys.
        assertTrue(InputRules.typingGoesToFocusedField(true));
        assertFalse(InputRules.typingGoesToFocusedField(false));
    }
}
