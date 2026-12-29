package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class MaskTest {

    @Test
    void combinators() {
        Mask mask = new Mask.And(List.of(
                new Mask.Block("minecraft:stone"),
                new Mask.Coordinate(p -> p[0] > 0)));
        assertTrue(mask.test(1, 0, 0, "minecraft:stone"));
        assertFalse(mask.test(0, 0, 0, "minecraft:stone"));
        assertFalse(mask.test(1, 0, 0, "minecraft:dirt"));
    }

    @Test
    void optimizerFoldsConstants() {
        Mask mask = new Mask.And(List.of(new Mask.Always(), new Mask.Block("minecraft:stone")));
        Mask optimized = Mask.optimize(mask);
        assertTrue(optimized instanceof Mask.Block);
        Mask never = Mask.optimize(new Mask.And(List.of(new Mask.Never(), new Mask.Always())));
        assertTrue(never instanceof Mask.Never);
        Mask notAlways = Mask.optimize(new Mask.Not(new Mask.Always()));
        assertTrue(notAlways instanceof Mask.Never);
    }

    @Test
    void scriptedElement() {
        Mask mask = new Mask.Scripted(Expression.parse("x > 0"));
        assertTrue(mask.test(1, 0, 0, "minecraft:stone"));
        assertFalse(mask.test(-1, 0, 0, "minecraft:stone"));
    }

    @Test
    void globalMaskState() {
        Mask.MaskState state = new Mask.MaskState();
        assertTrue(state.test(0, 0, 0, "minecraft:stone")); // no mask = pass
        state.set(new Mask.Block("minecraft:stone"));
        assertTrue(state.test(0, 0, 0, "minecraft:stone"));
        assertFalse(state.test(0, 0, 0, "minecraft:dirt"));
    }
}
