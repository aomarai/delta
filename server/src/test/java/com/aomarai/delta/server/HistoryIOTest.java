package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** HistoryIO disk persistence (#279): push/load/clear, chunk compaction, journal replay. */
class HistoryIOTest {

    @Test
    void pushAndLoadRoundTrips(@TempDir Path tmp) throws Exception {
        Path folder = tmp.resolve("history");
        HistoryIO.pushEntry(folder, new byte[]{1, 2, 3}, 0, 0);
        HistoryIO.pushEntry(folder, new byte[]{4, 5}, 1, 1);
        HistoryIO.pushEntry(folder, new byte[]{6}, 2, 2);
        var loaded = HistoryIO.loadHistory(folder);
        assertEquals(3, loaded.size());
        assertTrue(java.util.Arrays.equals(new byte[]{1, 2, 3}, loaded.get(0).payload()));
        assertTrue(java.util.Arrays.equals(new byte[]{4, 5}, loaded.get(1).payload()));
        assertTrue(java.util.Arrays.equals(new byte[]{6}, loaded.get(2).payload()));
    }

    @Test
    void chunkCompactionAtSixteen(@TempDir Path tmp) throws Exception {
        Path folder = tmp.resolve("history");
        for (int i = 0; i < 16; i++) {
            HistoryIO.pushEntry(folder, new byte[]{(byte) i}, i, i);
        }
        assertTrue(Files.exists(folder.resolve("chunk0.hist")));
        assertTrue(HistoryIO.loadHistory(folder).size() >= 16);
    }

    @Test
    void clearRemovesEntries(@TempDir Path tmp) {
        Path folder = tmp.resolve("history");
        HistoryIO.pushEntry(folder, new byte[]{1}, 0, 0);
        HistoryIO.clear(folder);
        assertEquals(0, HistoryIO.loadHistory(folder).size());
    }

    @Test
    void staleBufferWithoutJournalIsDiscardedOnLoad(@TempDir Path tmp) throws Exception {
        Path folder = tmp.resolve("history");
        HistoryIO.pushEntry(folder, new byte[]{9}, 0, 0);
        // Simulate a crash after staging but before journaling: a leftover
        // buffer.hist with no transaction must not corrupt the load.
        Files.write(folder.resolve("buffer.hist"), new byte[]{1, 2, 3});
        var loaded = HistoryIO.loadHistory(folder);
        assertEquals(1, loaded.size());
        assertTrue(java.util.Arrays.equals(new byte[]{9}, loaded.get(0).payload()));
    }
}
