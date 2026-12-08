package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Palette contract tests (issue #22): mapping round trip, deterministic
 * iteration, version rejection and bounds caps (§20.1, §20.2, §20.12).
 */
class BlockPaletteTest {

    private static BlockDescriptor stone() {
        return BlockDescriptor.of("minecraft:stone");
    }

    private static BlockDescriptor stairs(String facing, String half) {
        return BlockDescriptor.of("minecraft:oak_stairs", "facing", facing, "half", half);
    }

    @Test
    void descriptorPropertiesAreCanonicalSorted() {
        BlockDescriptor a = stairs("north", "top");
        BlockDescriptor b = stairs("north", "top");
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        // Same pair set in different input order canonicalizes to equality.
        BlockDescriptor reordered =
                BlockDescriptor.of("minecraft:oak_stairs", "half", "top", "facing", "north");
        assertEquals(a, reordered);
        assertArrayEquals(new String[] {"facing", "half"}, a.propertyKeys());
    }

    @Test
    void mappingRoundTripThroughSerialization() {
        BlockPalette palette = new BlockPalette();
        int stoneIndex = palette.assign(stone());
        int stairsIndex = palette.assign(stairs("north", "top"));
        palette.assign(stairs("south", "bottom"));

        assertEquals(0, stoneIndex);
        assertEquals(1, stairsIndex);
        assertEquals(stoneIndex, palette.indexOf(stone()));
        assertEquals(stairsIndex, palette.indexOf(stairs("north", "top")));
        assertEquals(-1, palette.indexOf(BlockDescriptor.of("minecraft:dirt")));

        BlockPalette restored = BlockPalette.deserialize(palette.serialize());
        assertEquals(palette.size(), restored.size());
        for (int i = 0; i < palette.size(); i++) {
            assertEquals(palette.descriptorAt(i), restored.descriptorAt(i));
            assertEquals(palette.indexOf(palette.descriptorAt(i)), i);
        }
        // Serialization is stable: re-serializing the restored palette yields
        // identical bytes (no hidden ordering state).
        assertArrayEquals(palette.serialize(), restored.serialize());
    }

    @Test
    void iterationIsDeterministicInsertionOrder() {
        BlockPalette first = new BlockPalette();
        first.assign(stone());
        first.assign(stairs("north", "top"));
        first.assign(stairs("south", "bottom"));

        BlockPalette second = new BlockPalette();
        second.assign(stone());
        second.assign(stairs("north", "top"));
        second.assign(stairs("south", "bottom"));

        // Same insertion sequence -> identical iteration and identical bytes.
        List<BlockDescriptor> a = new ArrayList<>();
        List<BlockDescriptor> b = new ArrayList<>();
        for (BlockDescriptor d : first.descriptors()) {
            a.add(d);
        }
        for (BlockDescriptor d : second.descriptors()) {
            b.add(d);
        }
        assertEquals(a, b);
        assertArrayEquals(first.serialize(), second.serialize());

        // Different insertion sequence -> different bytes (order is part of
        // the format; callers must insert deterministically, §21.9).
        BlockPalette third = new BlockPalette();
        third.assign(stairs("south", "bottom"));
        third.assign(stone());
        third.assign(stairs("north", "top"));
        boolean differs = false;
        for (int i = 0; i < first.serialize().length; i++) {
            if (first.serialize()[i] != third.serialize()[i]) {
                differs = true;
                break;
            }
        }
        assertEquals(3, third.size());
        assertEquals(true, differs);
    }

    @Test
    void unknownMagicAndNewerVersionAreRejected() {
        byte[] good = new BlockPalette().serialize();

        byte[] badMagic = good.clone();
        badMagic[0] = 'X';
        DeltaException magicError =
                assertThrows(DeltaException.class, () -> BlockPalette.deserialize(badMagic));
        assertEquals(ErrorCode.E_MALFORMED, magicError.code());

        // Bump the version field (bytes 4..7) to FORMAT_VERSION + 1.
        byte[] newer = good.clone();
        int version = BlockPalette.FORMAT_VERSION + 1;
        newer[4] = (byte) (version >>> 24);
        newer[5] = (byte) (version >>> 16);
        newer[6] = (byte) (version >>> 8);
        newer[7] = (byte) version;
        DeltaException versionError =
                assertThrows(DeltaException.class, () -> BlockPalette.deserialize(newer));
        assertEquals(ErrorCode.E_MALFORMED, versionError.code());

        // Corrupted entry content -> checksum mismatch. Build a palette with
        // one entry so the flip lands inside the name bytes (offset 16+),
        // not in a size field (whose corruption is correctly E_TOO_LARGE).
        BlockPalette populated = new BlockPalette();
        populated.assign(stone());
        byte[] goodPayload = populated.serialize();
        byte[] corrupted = goodPayload.clone();
        corrupted[20] ^= 0x55;
        DeltaException corruptError =
                assertThrows(DeltaException.class, () -> BlockPalette.deserialize(corrupted));
        assertEquals(ErrorCode.E_MALFORMED, corruptError.code());

        // Corrupting a declared size is rejected as too large before any
        // allocation (§20.1: parsers enforce maximum lengths before use).
        byte[] hostileCount = goodPayload.clone();
        hostileCount[8] = 0x7F;
        DeltaException sizeError =
                assertThrows(DeltaException.class, () -> BlockPalette.deserialize(hostileCount));
        assertEquals(ErrorCode.E_TOO_LARGE, sizeError.code());

        // Truncated input -> malformed, never an index error.
        byte[] truncated = new byte[good.length - 3];
        System.arraycopy(good, 0, truncated, 0, truncated.length);
        DeltaException truncationError =
                assertThrows(DeltaException.class, () -> BlockPalette.deserialize(truncated));
        assertEquals(ErrorCode.E_MALFORMED, truncationError.code());
    }

    @Test
    void capsAreEnforcedBeforeAllocation() {
        // Descriptor caps.
        String longName = "x".repeat(BlockDescriptor.MAX_NAME_BYTES + 1);
        DeltaException nameError = assertThrows(DeltaException.class,
                () -> BlockDescriptor.of(longName));
        assertEquals(ErrorCode.E_TOO_LARGE, nameError.code());

        String[] tooManyPairs = new String[2 * (BlockDescriptor.MAX_PROPERTIES + 1)];
        for (int i = 0; i < tooManyPairs.length; i += 2) {
            tooManyPairs[i] = "k" + i;
            tooManyPairs[i + 1] = "v";
        }
        DeltaException propsError = assertThrows(DeltaException.class,
                () -> BlockDescriptor.of("minecraft:stone", tooManyPairs));
        assertEquals(ErrorCode.E_TOO_LARGE, propsError.code());

        // Odd key-value count is malformed.
        DeltaException oddError = assertThrows(DeltaException.class,
                () -> BlockDescriptor.of("minecraft:stone", "facing"));
        assertEquals(ErrorCode.E_MALFORMED, oddError.code());

        // Palette entry cap: fill to MAX_ENTRIES, then refuse the next one
        // without growing (§20.12: 65,536 descriptors).
        BlockPalette palette = new BlockPalette();
        for (int i = 0; i < BlockPalette.MAX_ENTRIES; i++) {
            palette.assign(BlockDescriptor.of("m:test_" + i));
        }
        assertEquals(BlockPalette.MAX_ENTRIES, palette.size());
        DeltaException capError = assertThrows(DeltaException.class,
                () -> palette.assign(BlockDescriptor.of("m:one_too_many")));
        assertEquals(ErrorCode.E_TOO_LARGE, capError.code());
        assertEquals(BlockPalette.MAX_ENTRIES, palette.size());
    }

    @Test
    void stateIdBindingsAreSessionLocalAndNeverSerialized() {
        BlockPalette palette = new BlockPalette();
        int index = palette.assign(stone());
        palette.bindStateId(1234, index);
        assertEquals(index, palette.stateIdToIndex(1234));
        assertEquals(-1, palette.stateIdToIndex(9999));
        // Rebinding updates in place.
        palette.bindStateId(1234, index + 1);
        assertEquals(index + 1, palette.stateIdToIndex(1234));

        // A palette with bindings serializes identically to one without:
        // runtime ids never enter the format (§20.1).
        BlockPalette clean = new BlockPalette();
        clean.assign(stone());
        assertArrayEquals(palette.serialize(), clean.serialize());
    }

    @Test
    void descriptorOutOfRangeIsMalformed() {
        BlockPalette palette = new BlockPalette();
        palette.assign(stone());
        DeltaException error =
                assertThrows(DeltaException.class, () -> palette.descriptorAt(5));
        assertEquals(ErrorCode.E_MALFORMED, error.code());
        DeltaException negative =
                assertThrows(DeltaException.class, () -> palette.descriptorAt(-1));
        assertEquals(ErrorCode.E_MALFORMED, negative.code());
    }
}
