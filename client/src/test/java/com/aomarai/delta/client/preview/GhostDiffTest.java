package com.aomarai.delta.client.preview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * §5.2 steps 1–2 diff/cull invariants against faked chunk data (the
 * {@link PreviewCountsTest} pattern): changed-only geometry, no interior
 * faces between patch members, culling against unchanged target-state
 * neighbors, conservative emission against unknown neighbors, and the
 * canonical deterministic walk order.
 */
class GhostDiffTest {

    private record Pos(int x, int y, int z) {}

    /** Faked world view: loaded-chunk set, state map, visited positions. */
    private static final class FakeWorld {
        final Set<Long> loadedChunks = new HashSet<>();
        final Map<Pos, Integer> states = new HashMap<>();
        final List<Pos> visited = new ArrayList<>();

        PreviewWorldReader<Integer> reader() {
            return new PreviewWorldReader<>(
                    (chunkX, chunkZ) -> loadedChunks.contains(chunkKey(chunkX, chunkZ)),
                    (x, y, z) -> {
                        Pos pos = new Pos((int) x, (int) y, (int) z);
                        visited.add(pos);
                        return states.get(pos);
                    });
        }
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    private static Patch patchOf(SectionDelta... sections) {
        return Patch.of(new BlockDescriptor[] {BlockDescriptor.of("minecraft:stone")},
                List.of(sections));
    }

    private static int[] allMinusOneRefs() {
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(refs, -1);
        return refs;
    }

    /** Section with only the given local indices set to descriptor 0. */
    private static SectionDelta sectionWith(int sx, int sy, int sz, int... localIndices) {
        int[] refs = allMinusOneRefs();
        for (int i : localIndices) {
            refs[i] = 0;
        }
        return SectionDelta.fromDescriptorRefs(sx, sy, sz, refs);
    }

    /** Canonical local index (§21.1): (ly << 8) | (lz << 4) | lx. */
    private static int localIndex(int lx, int ly, int lz) {
        return (ly << 8) | (lz << 4) | lx;
    }

    private static GhostFace face(long x, long y, long z, GhostDirection dir) {
        return new GhostFace(x, y, z, dir);
    }

    @Test
    void changedBlockEmitsAllSixFacesWhenEveryNeighborDiffers() {
        FakeWorld world = new FakeWorld();
        world.loadedChunks.add(chunkKey(0, 0));
        Patch patch = patchOf(sectionWith(0, 0, 0, localIndex(1, 1, 1)));
        world.states.put(new Pos(1, 1, 1), 7); // changed vs target 5
        for (int[] offset : new int[][] {{-1, 0, 0}, {1, 0, 0}, {0, -1, 0},
                {0, 1, 0}, {0, 0, -1}, {0, 0, 1}}) {
            world.states.put(new Pos(1 + offset[0], 1 + offset[1], 1 + offset[2]), 3);
        }

        List<GhostFace> faces = GhostDiff.visibleFaces(patch, world.reader(),
                5, Objects::equals);

        assertEquals(6, faces.size());
        Set<GhostDirection> dirs = new HashSet<>();
        for (GhostFace f : faces) {
            assertEquals(new Pos(1, 1, 1), new Pos((int) f.x(), (int) f.y(), (int) f.z()));
            dirs.add(f.direction());
        }
        assertEquals(Set.of(GhostDirection.values()), dirs);
    }

    @Test
    void faceAgainstUnchangedTargetNeighborIsCulled() {
        FakeWorld world = new FakeWorld();
        world.loadedChunks.add(chunkKey(0, 0));
        Patch patch = patchOf(sectionWith(0, 0, 0, localIndex(1, 1, 1)));
        world.states.put(new Pos(1, 1, 1), 7); // changed vs target 5
        world.states.put(new Pos(2, 1, 1), 5); // neighbor ALREADY target → cull EAST
        for (int[] offset : new int[][] {{-1, 0, 0}, {0, -1, 0}, {0, 1, 0},
                {0, 0, -1}, {0, 0, 1}}) {
            world.states.put(new Pos(1 + offset[0], 1 + offset[1], 1 + offset[2]), 3);
        }

        List<GhostFace> faces = GhostDiff.visibleFaces(patch, world.reader(),
                5, Objects::equals);

        assertEquals(5, faces.size());
        assertTrue(faces.stream().noneMatch(f -> f.direction() == GhostDirection.EAST),
                "the boundary against unchanged target material must be culled");
    }

    @Test
    void interiorFacesBetweenTwoChangedBlocksAreCulled() {
        FakeWorld world = new FakeWorld();
        world.loadedChunks.add(chunkKey(0, 0));
        Patch patch = patchOf(sectionWith(0, 0, 0,
                localIndex(1, 1, 1), localIndex(2, 1, 1)));
        world.states.put(new Pos(1, 1, 1), 7);
        world.states.put(new Pos(2, 1, 1), 7);
        // Every outer neighbor loaded and different.
        for (int cx : new int[] {1, 2}) {
            for (int[] offset : new int[][] {{-1, 0, 0}, {1, 0, 0}, {0, -1, 0},
                    {0, 1, 0}, {0, 0, -1}, {0, 0, 1}}) {
                int nx = cx + offset[0];
                int nz = offset[2];
                if ((cx == 1 && offset[0] == 1) || (cx == 2 && offset[0] == -1)) {
                    continue; // the shared interior boundary
                }
                world.states.put(new Pos(nx, 1 + offset[1], 1 + nz), 3);
            }
        }

        List<GhostFace> faces = GhostDiff.visibleFaces(patch, world.reader(),
                5, Objects::equals);

        assertEquals(10, faces.size());
        assertTrue(faces.stream().noneMatch(
                f -> f.direction() == GhostDirection.EAST && f.x() == 1),
                "interior boundary must not emit");
        assertTrue(faces.stream().noneMatch(
                f -> f.direction() == GhostDirection.WEST && f.x() == 2),
                "interior boundary must not emit");
    }

    @Test
    void unchangedPositionsEmitNothing() {
        FakeWorld world = new FakeWorld();
        world.loadedChunks.add(chunkKey(0, 0));
        Patch patch = patchOf(sectionWith(0, 0, 0, localIndex(1, 1, 1)));
        world.states.put(new Pos(1, 1, 1), 5); // current == target → no change
        for (int[] offset : new int[][] {{-1, 0, 0}, {1, 0, 0}, {0, -1, 0},
                {0, 1, 0}, {0, 0, -1}, {0, 0, 1}}) {
            world.states.put(new Pos(1 + offset[0], 1 + offset[1], 1 + offset[2]), 3);
        }

        List<GhostFace> faces = GhostDiff.visibleFaces(patch, world.reader(),
                5, Objects::equals);

        assertTrue(faces.isEmpty(), "positions already showing the target emit no geometry");
    }

    @Test
    void unloadedPatchPositionsEmitNothing() {
        FakeWorld world = new FakeWorld();
        // Chunk (1,0) NOT loaded — §5.3 unknown: counts cover it, no geometry.
        Patch patch = patchOf(sectionWith(1, 0, 0, localIndex(0, 0, 0)));

        List<GhostFace> faces = GhostDiff.visibleFaces(patch, world.reader(),
                5, Objects::equals);

        assertTrue(faces.isEmpty());
    }

    @Test
    void unloadedNeighborEmitsConservatively() {
        FakeWorld world = new FakeWorld();
        world.loadedChunks.add(chunkKey(0, 0));
        Patch patch = patchOf(sectionWith(0, 0, 0, localIndex(15, 1, 1)));
        world.states.put(new Pos(15, 1, 1), 7);
        for (int[] offset : new int[][] {{-1, 0, 0}, {0, -1, 0}, {0, 1, 0},
                {0, 0, -1}, {0, 0, 1}}) {
            world.states.put(new Pos(15 + offset[0], 1 + offset[1], 1 + offset[2]), 3);
        }
        // EAST neighbor (16,1,1) is in unloaded chunk (1,0): §5.3 unknown —
        // conservative emit, never a guess.

        List<GhostFace> faces = GhostDiff.visibleFaces(patch, world.reader(),
                5, Objects::equals);

        assertEquals(6, faces.size());
        assertTrue(faces.stream().anyMatch(f -> f.direction() == GhostDirection.EAST),
                "unknown neighbor must not cull");
    }

    @Test
    void keepPositionsAreSkippedWithoutWorldReads() {
        FakeWorld world = new FakeWorld();
        world.loadedChunks.add(chunkKey(0, 0));
        world.loadedChunks.add(chunkKey(0, -1)); // the z=-1 neighbor's chunk column
        // Only local index 5 is a member; every other position is KEEP.
        Patch patch = patchOf(sectionWith(0, 0, 0, localIndex(5, 0, 0)));

        List<GhostFace> faces = GhostDiff.visibleFaces(patch, world.reader(),
                5, Objects::equals);

        assertEquals(6, faces.size()); // all neighbors loaded (null ≠ target) → emit
        assertTrue(faces.stream().allMatch(
                f -> f.x() == 5 && f.y() == 0 && f.z() == 0));
        // READS are part of the invariant: only the changed position and
        // the six neighbors its faces need are ever looked up — no KEEP
        // position may be read (AGENTS L74).
        Set<Pos> allowed = new HashSet<>();
        allowed.add(new Pos(5, 0, 0));
        allowed.add(new Pos(4, 0, 0));
        allowed.add(new Pos(6, 0, 0));
        allowed.add(new Pos(5, -1, 0));
        allowed.add(new Pos(5, 1, 0));
        allowed.add(new Pos(5, 0, -1));
        allowed.add(new Pos(5, 0, 1));
        assertEquals(allowed.size(), world.visited.size());
        assertTrue(world.visited.stream().allMatch(allowed::contains),
                "no KEEP position may be read");
    }

    @Test
    void emptyPatchEmitsNoFaces() {
        FakeWorld world = new FakeWorld();
        world.loadedChunks.add(chunkKey(0, 0));

        List<GhostFace> faces = GhostDiff.visibleFaces(Patch.empty(),
                world.reader(), 5, Objects::equals);

        assertTrue(faces.isEmpty());
    }

    @Test
    void faceOrderIsCanonicalSectionAndDirectionOrder() {
        FakeWorld world = new FakeWorld();
        world.loadedChunks.add(chunkKey(0, 0));
        // Members at local indices 0 and 1 → (0,0,0) then (1,0,0); their
        // shared boundary is interior. Neighbors: unset (null ≠ target).
        Patch patch = patchOf(sectionWith(0, 0, 0,
                localIndex(0, 0, 0), localIndex(1, 0, 0)));

        List<GhostFace> faces = GhostDiff.visibleFaces(patch, world.reader(),
                5, Objects::equals);

        List<GhostFace> expected = List.of(
                face(0, 0, 0, GhostDirection.NORTH),
                face(0, 0, 0, GhostDirection.SOUTH),
                face(0, 0, 0, GhostDirection.WEST),
                face(0, 0, 0, GhostDirection.DOWN),
                face(0, 0, 0, GhostDirection.UP),
                face(1, 0, 0, GhostDirection.NORTH),
                face(1, 0, 0, GhostDirection.SOUTH),
                face(1, 0, 0, GhostDirection.EAST),
                face(1, 0, 0, GhostDirection.DOWN),
                face(1, 0, 0, GhostDirection.UP));
        assertEquals(expected, faces);
    }

    @Test
    void negativeSectionCoordinatesDecodeFromTheSectionBase() {
        FakeWorld world = new FakeWorld();
        world.loadedChunks.add(chunkKey(-1, -1));
        Patch patch = patchOf(sectionWith(-1, -1, -1, localIndex(15, 15, 15)));
        world.states.put(new Pos(-1, -1, -1), 7);

        List<GhostFace> faces = GhostDiff.visibleFaces(patch, world.reader(),
                5, Objects::equals);

        assertEquals(6, faces.size());
        assertTrue(faces.stream().allMatch(f -> f.x() == -1 && f.y() == -1 && f.z() == -1));
    }
}
