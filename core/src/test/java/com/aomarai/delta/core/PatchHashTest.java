package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * The completion wire hash must be exactly the golden-fixture digest of
 * the serialized artifact (§21.9): the streaming path in
 * {@link PatchHash#hexOf(Patch)} and {@link Patch#serialize()} feed
 * identical bytes — §20.3 body plus the §20.1 big-endian CRC32 footer —
 * through SHA-256.
 */
class PatchHashTest {

    @Test
    void hexOfStreamsIdenticalBytesToSerialize() {
        // Crosses section boundaries on all three axes; exercises the
        // descriptor table and section bodies.
        Patch patch = new FillOperation(BlockDescriptor.of("minecraft:stone"),
                Selection.box(0, 64, 0, 20, 66, 20), 7L).toPatch();
        assertEquals(PatchHash.hex(patch.serialize()), PatchHash.hexOf(patch));
    }

    @Test
    void hexOfEmptyPatchMatchesSerialize() {
        Patch empty = Patch.empty();
        assertEquals(PatchHash.hex(empty.serialize()), PatchHash.hexOf(empty));
    }
}
