package com.aomarai.delta.client.preview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Unknown-vs-real semantics of the preview seam (§5.3): a loaded chunk
 * column reports loaded, an unloaded column reports the unknown signal
 * instead of throwing or guessing, positions outside the dimension's
 * build extent (§21.2) report unknown through the height-range
 * predicate, and state reads pass through when loaded and refuse with a
 * programming error when not. Faked probe and states keep the test free
 * of any registry bootstrap.
 */
class PreviewWorldReaderTest {

    /** Probe faked with a loaded-chunk set; records the last coords it saw. */
    private static final class FakeProbe implements PreviewWorldReader.ChunkProbe {
        private final Set<Long> loadedChunks;
        int lastChunkX;
        int lastChunkZ;

        FakeProbe(Set<Long> loadedChunks) {
            this.loadedChunks = loadedChunks;
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            lastChunkX = chunkX;
            lastChunkZ = chunkZ;
            return loadedChunks.contains(chunkKey(chunkX, chunkZ));
        }
    }

    /** States faked with a constant; records the last position it saw. */
    private static final class FakeStates implements PreviewWorldReader.ChunkStates<Integer> {
        long lastX;
        long lastY;
        long lastZ;

        @Override
        public Integer stateAt(long x, long y, long z) {
            lastX = x;
            lastY = y;
            lastZ = z;
            return 42;
        }
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    @Test
    void loadedColumnReportsLoaded() {
        PreviewWorldReader<Integer> reader =
                new PreviewWorldReader<>(new FakeProbe(Set.of(chunkKey(0, 0))), new FakeStates());

        assertTrue(reader.isLoaded(5, 64, 5));
    }

    @Test
    void unloadedColumnReportsUnknownSignalInsteadOfThrowing() {
        PreviewWorldReader<Integer> reader =
                new PreviewWorldReader<>(new FakeProbe(Set.of()), new FakeStates());

        // §5.3: unknown is a signal, not an exception and not a guess.
        assertFalse(reader.isLoaded(5, 64, 5));
    }

    @Test
    void stateAtPassesThroughWhenLoaded() {
        FakeStates states = new FakeStates();
        PreviewWorldReader<Integer> reader =
                new PreviewWorldReader<>(new FakeProbe(Set.of(chunkKey(0, 0))), states);

        assertEquals(42, reader.stateAt(5, 64, 5));
        assertEquals(5, states.lastX);
        assertEquals(64, states.lastY);
        assertEquals(5, states.lastZ);
    }

    @Test
    void stateAtRefusesUnloadedPositionWithProgrammingError() {
        PreviewWorldReader<Integer> reader =
                new PreviewWorldReader<>(new FakeProbe(Set.of()), new FakeStates());

        assertThrows(IllegalStateException.class, () -> reader.stateAt(5, 64, 5));
    }

    @Test
    void negativeCoordinatesMapByFloorDivisionAndIgnoreY() {
        FakeProbe probe = new FakeProbe(Set.of(chunkKey(-2, -2)));
        PreviewWorldReader<Integer> reader = new PreviewWorldReader<>(probe, new FakeStates());

        // (-17, *, -32) → chunk (-2, -2): loaded; y does not pick columns.
        assertTrue(reader.isLoaded(-17, 5, -32));
        assertTrue(reader.isLoaded(-17, 200, -32));
        // (-16, *, -32) → chunk (-1, -2): not loaded.
        assertFalse(reader.isLoaded(-16, 5, -32));
        // (-17, *, -16) → chunk (-2, -1): not loaded.
        assertFalse(reader.isLoaded(-17, 5, -16));
        // The probe saw the floor-divided chunk coordinates.
        assertEquals(-2, probe.lastChunkX);
        assertEquals(-1, probe.lastChunkZ);
    }

    @Test
    void outOfBuildHeightPositionsReportUnknownEvenWhenLoaded() {
        PreviewWorldReader<Integer> reader = new PreviewWorldReader<>(
                new FakeProbe(Set.of(chunkKey(0, 0))), new FakeStates(),
                PreviewWorldReader.buildHeightRange(-64, 384));

        assertTrue(reader.isLoaded(5, 64, 5));           // inside range
        assertFalse(reader.isLoaded(5, 321, 5));          // >= min+height
        assertFalse(reader.isLoaded(5, -65, 5));          // below minimum
        assertThrows(IllegalStateException.class, () -> reader.stateAt(5, 321, 5));
    }

    @Test
    void buildHeightRangeCoversTheDimensionExtent() {
        java.util.function.LongPredicate range = PreviewWorldReader.buildHeightRange(-64, 384);
        assertTrue(range.test(-64));
        assertTrue(range.test(319));
        assertFalse(range.test(320));
        assertFalse(range.test(-65));
    }

}
