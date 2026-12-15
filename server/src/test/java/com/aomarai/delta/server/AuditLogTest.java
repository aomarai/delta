package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The dedicated audit-log file (§25.3, #146): the UTC timestamp
 * prefix, the bounded queryable ring (newest last, window trim),
 * size-based rotation with the file-count retention bound, and the
 * §25.4 purge that removes one actor's records from the ring AND from
 * every file of the rotation family. Knobs are explicit constructor
 * seams — DeltaConfig is never read here (the RequestRateLimiter /
 * HistoryStore pattern).
 */
class AuditLogTest {

    private static AuditLog log(Path dir, int maxFileBytes, int maxFiles, int window) {
        return new AuditLog(() -> dir, () -> maxFileBytes, () -> maxFiles, () -> window);
    }

    @Test
    void recordPrefixesUtcTimestampAndKeepsTheRingNewestLast(@TempDir Path dir) {
        AuditLog audit = log(dir, 10_000, 3, 5);
        audit.record("first body");
        audit.record("second body");
        List<String> recent = audit.recent(100);
        assertEquals(2, recent.size());
        assertTrue(recent.get(0).matches(
                        "^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z first body$"),
                "ISO-8601 UTC prefix: " + recent.get(0));
        assertTrue(recent.get(1).endsWith("second body"), "the ring is newest-last");
        assertTrue(audit.recent(0).isEmpty());
    }

    @Test
    void windowTrimsTheRing(@TempDir Path dir) {
        AuditLog audit = log(dir, 10_000, 3, 3);
        for (int i = 0; i < 10; i++) {
            audit.record("body-" + i);
        }
        List<String> recent = audit.recent(100);
        assertEquals(3, recent.size());
        assertTrue(recent.get(0).endsWith("body-7"), "oldest trimmed: " + recent.get(0));
        assertTrue(recent.get(2).endsWith("body-9"), "newest survives");
    }

    @Test
    void rotationKeepsTheFamilyAtMaxFiles(@TempDir Path dir) {
        AuditLog audit = log(dir, 200, 3, 100);
        for (int i = 0; i < 40; i++) {
            audit.record("padding-" + i + "-0123456789abcdef");
        }
        assertTrue(Files.exists(dir.resolve("delta-audit.log")));
        assertTrue(Files.exists(dir.resolve("delta-audit.log.1")));
        assertTrue(Files.exists(dir.resolve("delta-audit.log.2")));
        assertFalse(Files.exists(dir.resolve("delta-audit.log.3")), "retention bound");
    }

    @Test
    void maxFilesOneDropsOverflow(@TempDir Path dir) {
        AuditLog audit = log(dir, 150, 1, 100);
        for (int i = 0; i < 20; i++) {
            audit.record("padding-" + i + "-0123456789abcdef");
        }
        assertTrue(Files.exists(dir.resolve("delta-audit.log")));
        assertFalse(Files.exists(dir.resolve("delta-audit.log.1")),
                "max_files=1 keeps no rotation");
    }

    @Test
    void purgeRemovesMatchingRecordsFromRingAndFile(@TempDir Path dir) throws IOException {
        AuditLog audit = log(dir, 10_000, 3, 100);
        UUID target = UUID.nameUUIDFromBytes("purge-target".getBytes(StandardCharsets.UTF_8));
        UUID other = UUID.nameUUIDFromBytes("purge-other".getBytes(StandardCharsets.UTF_8));
        audit.record("Delta op accepted (command): actor=" + target + " (Alice) requestId=1");
        audit.record("Delta op accepted (command): actor=" + other + " (Bob) requestId=2");
        audit.record("Delta admin action: actor=console (Server) action=admin.reload "
                + "outcome=completed");
        assertEquals(1, audit.purge(target.toString()));
        List<String> recent = audit.recent(100);
        assertEquals(2, recent.size());
        String marker = "actor=" + target + " (";
        for (String line : recent) {
            assertFalse(line.contains(marker), "purged from the ring: " + line);
        }
        String disk = Files.readString(dir.resolve("delta-audit.log"), StandardCharsets.UTF_8);
        assertFalse(disk.contains(marker), "purged from the file");
        assertTrue(disk.contains("actor=" + other + " ("), "the other actor survives");
    }

    @Test
    void purgeRewritesTheWholeFamily(@TempDir Path dir) throws IOException {
        AuditLog audit = log(dir, 200, 3, 100);
        UUID target = UUID.nameUUIDFromBytes("purge-target".getBytes(StandardCharsets.UTF_8));
        String marker = "actor=" + target + " (";
        for (int i = 0; i < 8; i++) {
            audit.record("filler-" + i + "-0123456789");
        }
        audit.record("actor=" + target + " (Alice) requestId=1");
        for (int i = 0; i < 4; i++) {
            audit.record("tail-" + i + "-0123456789");
        }
        int family = 0;
        for (String suffix : new String[] {"", ".1", ".2"}) {
            if (Files.exists(dir.resolve("delta-audit.log" + suffix))) {
                family++;
            }
        }
        assertTrue(family >= 2, "the leg should have rotated at least once");
        assertEquals(1, audit.purge(target.toString()));
        for (String suffix : new String[] {"", ".1", ".2"}) {
            Path f = dir.resolve("delta-audit.log" + suffix);
            if (Files.exists(f)) {
                assertFalse(Files.readString(f, StandardCharsets.UTF_8).contains(marker),
                        "marker leak in " + f);
            }
        }
    }
}
