package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class MagicSelectTest {

    private static java.util.function.Function<int[], String> accessor() {
        // 3x3 stone plane at y=0, x/z in [-1..1], with a dirt border.
        return p -> (p[1] == 0 && Math.abs(p[0]) <= 1 && Math.abs(p[2]) <= 1)
                ? "minecraft:stone" : "minecraft:dirt";
    }

    @Test
    void sameBlockFaceConnectedFloodFillsStonePlane() {
        PositionSet result = MagicSelect.floodFill(0, 0, 0, accessor(),
                MagicSelect.SAME_BLOCK_ONLY | MagicSelect.FACE_CONNECTED, 1000);
        assertEquals(9, result.size());
    }

    @Test
    void withoutSameBlockAllBlocksConnect() {
        PositionSet result = MagicSelect.floodFill(0, 0, 0, accessor(),
                MagicSelect.FACE_CONNECTED, 5);
        assertEquals(5, result.size()); // capped
    }

    @Test
    void modesCombine() {
        PositionSet existing = new PositionSet();
        existing.add(0, 0, 0);
        existing.add(1, 0, 0);
        PositionSet result = new PositionSet();
        result.add(1, 0, 0);
        result.add(2, 0, 0);
        assertEquals(2, MagicSelect.apply(existing, result, MagicSelect.Mode.REPLACE).size());
        assertEquals(3, MagicSelect.apply(existing, result, MagicSelect.Mode.ADD).size());
        assertEquals(1, MagicSelect.apply(existing, result, MagicSelect.Mode.SUBTRACT).size());
        assertEquals(1, MagicSelect.apply(existing, result, MagicSelect.Mode.INTERSECT).size());
    }
}
