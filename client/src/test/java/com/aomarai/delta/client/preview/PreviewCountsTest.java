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
 * §5.2 step 1 / §5.3 counting semantics against faked chunk data: KEEP
 * positions are neither visited nor counted, loaded positions classify
 * changed-vs-unchanged through the injected identity test, and unloaded
 * positions classify unknown — never an exception and never a guess.
 * Section-base decoding uses the canonical order (§21.1).
 */
class PreviewCountsTest {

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

    @Test
    void countsChangedAndUnknownAcrossLoadedAndUnloadedSections() {
        FakeWorld world = new FakeWorld();
        world.loadedChunks.add(chunkKey(0, 0));
        // Section (0,0,0): member at local (lx=0,ly=0,lz=0) → state 7 vs
        // target 5 → changed; member at local index 1 → (1,0,0), state 5 →
        // unchanged. Section (1,0,0): chunk (1,0) not loaded → unknown.
        int[] refsA = allMinusOneRefs();
        refsA[0] = 0;
        refsA[1] = 0;
        int[] refsB = allMinusOneRefs();
        refsB[0] = 0;
        Patch patch = patchOf(
                SectionDelta.fromDescriptorRefs(0, 0, 0, refsA),
                SectionDelta.fromDescriptorRefs(1, 0, 0, refsB));
        world.states.put(new Pos(0, 0, 0), 7);
        world.states.put(new Pos(1, 0, 0), 5);

        PreviewCounts.Counts counts = PreviewCounts.count(
                patch, world.reader(), 5, Objects::equals);

        assertEquals(1, counts.changed());
        assertEquals(1, counts.unknown());
    }

    @Test
    void keepPositionsAreNeitherCountedNorVisited() {
        FakeWorld world = new FakeWorld();
        world.loadedChunks.add(chunkKey(0, 0));
        // Single member at the last local index (15,15,15); everything
        // else is KEEP and must be skipped without any world read.
        int[] refs = allMinusOneRefs();
        refs[4095] = 0;
        Patch patch = patchOf(SectionDelta.fromDescriptorRefs(0, 0, 0, refs));
        world.states.put(new Pos(15, 15, 15), 1);

        PreviewCounts.Counts counts = PreviewCounts.count(
                patch, world.reader(), 1, Objects::equals);

        assertEquals(0, counts.changed());
        assertEquals(0, counts.unknown());
        assertEquals(1, world.visited.size());
        assertEquals(new Pos(15, 15, 15), world.visited.get(0));
    }

    @Test
    void negativeSectionCoordinatesDecodeFromTheSectionBase() {
        FakeWorld world = new FakeWorld();
        world.loadedChunks.add(chunkKey(-1, -1));
        // Member at local (lx=1, ly=3, lz=2): base (-16,-16,-16) + local
        // → (-15,-13,-14), in loaded chunk (-1,-1).
        int[] refs = allMinusOneRefs();
        refs[(3 << 8) | (2 << 4) | 1] = 0;
        Patch patch = patchOf(SectionDelta.fromDescriptorRefs(-1, -1, -1, refs));
        world.states.put(new Pos(-15, -13, -14), 9);

        PreviewCounts.Counts counts = PreviewCounts.count(
                patch, world.reader(), 5, Objects::equals);

        assertEquals(1, counts.changed());
        assertEquals(0, counts.unknown());
        assertEquals(List.of(new Pos(-15, -13, -14)), world.visited);
    }

    @Test
    void emptyPatchCountsNothing() {
        FakeWorld world = new FakeWorld();

        PreviewCounts.Counts counts = PreviewCounts.count(
                Patch.empty(), world.reader(), 5, Objects::equals);

        assertEquals(0, counts.changed());
        assertEquals(0, counts.unknown());
        assertTrue(world.visited.isEmpty());
    }
}
