package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

/**
 * Paste-transform composition laws (#135, §21.6): the anchor composition
 * translate(−origin) → rotate → mirror → translate(+destination|origin),
 * the exact cell positions every primitive produces (integer-exact, no
 * rounding), the rotate-then-mirror composition order, cut's single-
 * descriptor removal ({@code replaceWith}) and the world-check scan
 * ({@code Bounds}). Pure over core types; the #137 blob section adds MC
 * VALUE types only (BlockPos, CompoundTag) — still no game bootstrap,
 * deterministic (§21.9).
 *
 * <p>Fixture: one section at (0, −4, 0) — world base (0, −64, 0) — with
 * three cells: A stone at relative (0,0,0), B dirt at relative (2,0,1),
 * C stone at relative (1,1,0). The recorded origin is A's world position
 * (0, −64, 0), as a real capture's is.
 */
class ClipboardTransformsTest {

    private static final BlockDescriptor STONE = BlockDescriptor.of("minecraft:stone");
    private static final BlockDescriptor DIRT = BlockDescriptor.of("minecraft:dirt");
    private static final BlockDescriptor AIR = BlockDescriptor.of("minecraft:air");

    private static final int ORIGIN_X = 0;
    private static final int ORIGIN_Y = -64;
    private static final int ORIGIN_Z = 0;

    private static Patch fixture() {
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(refs, -1);
        refs[0] = 0;    // A: relative (0,0,0), stone
        refs[18] = 1;   // B: relative (2,0,1), dirt  — (ly=0, lz=1, lx=2)
        refs[257] = 0;  // C: relative (1,1,0), stone  — (ly=1, lz=0, lx=1)
        return Patch.of(new BlockDescriptor[] {STONE, DIRT},
                List.of(SectionDelta.fromDescriptorRefs(0, -4, 0, refs)));
    }

    /** Sorted world positions of every non-KEEP cell ("x,y,z"). */
    private static List<String> positions(Patch patch) {
        List<String> out = new ArrayList<>();
        for (SectionDelta section : patch.sections()) {
            long baseX = (long) section.sectionX() << 4;
            long baseY = (long) section.sectionY() << 4;
            long baseZ = (long) section.sectionZ() << 4;
            int[] locals = section.states();
            for (int i = 0; i < locals.length; i++) {
                if (locals[i] != SectionDelta.KEEP) {
                    out.add((baseX + (i & 15)) + "," + (baseY + (i >> 8)) + ","
                            + (baseZ + ((i >> 4) & 15)));
                }
            }
        }
        out.sort(String::compareTo);
        return out;
    }

    private static List<String> sorted(String... values) {
        List<String> out = new ArrayList<>(Arrays.asList(values));
        out.sort(String::compareTo);
        return out;
    }

    @Test
    void identityIsTheRawPatch() {
        Patch patch = fixture();
        assertSame(patch, ClipboardTransforms.apply(patch, ORIGIN_X, ORIGIN_Y, ORIGIN_Z,
                0, 0, 0, false, 0, null),
                "no destination, no rotation, no mirror: the raw patch, byte-exact");
    }

    @Test
    void destinationAnchorsAtTheRecordedOrigin() {
        Patch transformed = ClipboardTransforms.apply(fixture(), ORIGIN_X, ORIGIN_Y,
                ORIGIN_Z, 100, 64, 100, true, 0, null);
        assertEquals(sorted("100,64,100", "102,64,101", "101,65,100"),
                positions(transformed));
    }

    @Test
    void inPlacePasteWithoutTransformIsTheRawPositions() {
        assertEquals(sorted("0,-64,0", "2,-64,1", "1,-63,0"),
                positions(ClipboardTransforms.apply(fixture(), ORIGIN_X, ORIGIN_Y,
                        ORIGIN_Z, 0, 0, 0, false, 0, null)));
    }

    @Test
    void quarterTurnOneAboutTheOrigin() {
        // Core k=1 maps (x,z)→(z,−x): B relative (2,0,1) → (1,0,−2);
        // C relative (1,1,0) → (0,1,−1). A sits on the axis.
        Patch transformed = ClipboardTransforms.apply(fixture(), ORIGIN_X, ORIGIN_Y,
                ORIGIN_Z, 0, 0, 0, false, 1, null);
        assertEquals(sorted("0,-64,0", "1,-64,-2", "0,-63,-1"), positions(transformed));
    }

    @Test
    void halfTurnAboutTheOrigin() {
        Patch transformed = ClipboardTransforms.apply(fixture(), ORIGIN_X, ORIGIN_Y,
                ORIGIN_Z, 0, 0, 0, false, 2, null);
        assertEquals(sorted("0,-64,0", "-2,-64,-1", "-1,-63,0"), positions(transformed));
    }

    @Test
    void quarterTurnThreeAboutTheOrigin() {
        // k=3 maps (x,z)→(−z,x): B (2,0,1) → (−1,0,2); C (1,1,0) → (0,1,1).
        Patch transformed = ClipboardTransforms.apply(fixture(), ORIGIN_X, ORIGIN_Y,
                ORIGIN_Z, 0, 0, 0, false, 3, null);
        assertEquals(sorted("-1,-64,2", "0,-64,0", "0,-63,1"), positions(transformed));
    }

    @Test
    void mirrorZFlipsTheZAxisInPlace() {
        Patch transformed = ClipboardTransforms.apply(fixture(), ORIGIN_X, ORIGIN_Y,
                ORIGIN_Z, 0, 0, 0, false, 0, Patch.MirrorAxis.Z);
        assertEquals(sorted("0,-64,0", "2,-64,-1", "1,-63,0"), positions(transformed));
    }

    @Test
    void mirrorXFlipsTheXAxisInPlace() {
        Patch transformed = ClipboardTransforms.apply(fixture(), ORIGIN_X, ORIGIN_Y,
                ORIGIN_Z, 0, 0, 0, false, 0, Patch.MirrorAxis.X);
        assertEquals(sorted("-2,-64,1", "0,-64,0", "-1,-63,0"), positions(transformed));
    }

    @Test
    void mirrorYFlipsTheYAxisInPlace() {
        // Only C is off the y=0 plane: relative (1,1,0) → (1,−1,0).
        Patch transformed = ClipboardTransforms.apply(fixture(), ORIGIN_X, ORIGIN_Y,
                ORIGIN_Z, 0, 0, 0, false, 0, Patch.MirrorAxis.Y);
        assertEquals(sorted("0,-64,0", "2,-64,1", "1,-65,0"), positions(transformed));
    }

    @Test
    void compositionOrderIsRotateThenMirror() {
        // k=1 + X: B (2,0,1) → k=1 → (1,0,−2) → X mirror → (−1,0,−2).
        // The reverse order would give (1,0,2) — the assertion pins it.
        Patch transformed = ClipboardTransforms.apply(fixture(), ORIGIN_X, ORIGIN_Y,
                ORIGIN_Z, 0, 0, 0, false, 1, Patch.MirrorAxis.X);
        assertEquals(sorted("-1,-64,-2", "0,-64,0", "0,-63,-1"), positions(transformed));
    }

    @Test
    void destinationWithRotationAnchorsTheRotatedPatch() {
        Patch transformed = ClipboardTransforms.apply(fixture(), ORIGIN_X, ORIGIN_Y,
                ORIGIN_Z, 100, 64, 100, true, 1, null);
        assertEquals(sorted("100,64,100", "101,64,98", "100,65,99"),
                positions(transformed));
    }

    @Test
    void arbitraryOriginAndDestinationComposePurely() {
        // origin (5,10,−5), destination (0,0,0): every cell shifts by
        // dest − origin exactly (integer-exact, §21.6).
        Patch transformed = ClipboardTransforms.apply(fixture(), 5, 10, -5,
                0, 0, 0, true, 0, null);
        assertEquals(sorted("-5,-74,5", "-3,-74,6", "-4,-73,5"),
                positions(transformed));
    }

    @Test
    void replaceWithKeepsPositionsAndCollapsesTheTable() {
        Patch removed = ClipboardTransforms.replaceWith(fixture(), AIR);
        assertEquals(positions(fixture()), positions(removed),
                "cut removes exactly the captured positions");
        assertEquals(1, removed.descriptorTable().length);
        assertEquals(AIR, removed.descriptorTable()[0]);
    }

    @Test
    void replaceWithEmptyPatchIsTheIdentity() {
        assertTrue(ClipboardTransforms.replaceWith(Patch.empty(), AIR).isEmpty());
    }

    @Test
    void scanBoundsAndCount() {
        ClipboardTransforms.Bounds bounds = ClipboardTransforms.scan(fixture()).orElseThrow();
        assertEquals(0, bounds.minX());
        assertEquals(-64, bounds.minY());
        assertEquals(0, bounds.minZ());
        assertEquals(2, bounds.maxX());
        assertEquals(-63, bounds.maxY());
        assertEquals(1, bounds.maxZ());
        assertEquals(3, bounds.cellCount());
    }

    @Test
    void scanEmptyPatchIsEmpty() {
        assertTrue(ClipboardTransforms.scan(Patch.empty()).isEmpty());
    }

    // --- #137: block-entity blob transforms (§4.5 paste composition) ---

    /** The fixture patch's three cells as blobs: same positions, empty payloads. */
    private static Map<BlockPos, CompoundTag> fixtureBlobs() {
        Map<BlockPos, CompoundTag> blobs = new HashMap<>();
        blobs.put(new BlockPos(0, -64, 0), new CompoundTag());
        blobs.put(new BlockPos(2, -64, 1), new CompoundTag());
        blobs.put(new BlockPos(1, -63, 0), new CompoundTag());
        return Map.copyOf(blobs);
    }

    /** Sorted world positions of a blob map — the "x,y,z" form of positions(). */
    private static List<String> blobPositions(Map<BlockPos, CompoundTag> blobs) {
        List<String> out = new ArrayList<>();
        for (BlockPos pos : blobs.keySet()) {
            out.add(pos.getX() + "," + pos.getY() + "," + pos.getZ());
        }
        out.sort(String::compareTo);
        return out;
    }

    /** One paste configuration: destination, quarter-turns and mirror axis. */
    private record BlobConfig(int destX, int destY, int destZ, boolean hasDestination,
            int quarterTurns, Patch.MirrorAxis mirrorAxis) {}

    @Test
    void blockEntitiesIdentityReturnsTheRawMap() {
        Map<BlockPos, CompoundTag> blobs = fixtureBlobs();
        assertSame(blobs, ClipboardTransforms.applyBlockEntities(blobs, ORIGIN_X, ORIGIN_Y,
                ORIGIN_Z, 0, 0, 0, false, 0, null));
    }

    @Test
    void blockEntitiesEmptyMapReturnsTheRawMap() {
        Map<BlockPos, CompoundTag> empty = Map.of();
        assertSame(empty, ClipboardTransforms.applyBlockEntities(empty, ORIGIN_X, ORIGIN_Y,
                ORIGIN_Z, 100, 64, 100, true, 1, Patch.MirrorAxis.Z));
    }

    @Test
    void blockEntitiesMatchThePatchTransformCellForCell() {
        // The SAME fixture cells under the SAME compositions: every blob
        // position must equal the transformed patch's cell positions —
        // the blob math is the patch math, not a second implementation.
        Map<BlockPos, CompoundTag> blobs = fixtureBlobs();
        Patch patch = fixture();
        List<BlobConfig> configs = List.of(
                new BlobConfig(0, 0, 0, false, 0, null),
                new BlobConfig(100, 64, 100, true, 0, null),
                new BlobConfig(0, 0, 0, false, 1, null),
                new BlobConfig(0, 0, 0, false, 2, null),
                new BlobConfig(0, 0, 0, false, 3, null),
                new BlobConfig(0, 0, 0, false, 0, Patch.MirrorAxis.X),
                new BlobConfig(0, 0, 0, false, 0, Patch.MirrorAxis.Y),
                new BlobConfig(0, 0, 0, false, 0, Patch.MirrorAxis.Z),
                new BlobConfig(0, 0, 0, false, 1, Patch.MirrorAxis.X),
                new BlobConfig(100, 64, 100, true, 1, Patch.MirrorAxis.Y));
        for (BlobConfig config : configs) {
            List<String> expected = positions(ClipboardTransforms.apply(patch,
                    ORIGIN_X, ORIGIN_Y, ORIGIN_Z, config.destX(), config.destY(),
                    config.destZ(), config.hasDestination(), config.quarterTurns(),
                    config.mirrorAxis()));
            List<String> actual = blobPositions(ClipboardTransforms.applyBlockEntities(blobs,
                    ORIGIN_X, ORIGIN_Y, ORIGIN_Z, config.destX(), config.destY(),
                    config.destZ(), config.hasDestination(), config.quarterTurns(),
                    config.mirrorAxis()));
            assertEquals(expected, actual, "config " + config);
        }
    }
}
