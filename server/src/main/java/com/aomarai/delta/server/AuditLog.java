package com.aomarai.delta.server;

import com.aomarai.delta.DeltaConfig;
import com.aomarai.delta.DeltaMod;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.neoforged.fml.loading.FMLPaths;

/**
 * The dedicated audit-log file (§25.3, #146): every structured record
 * {@link OpAudit} renders is appended here with a UTC timestamp, in
 * addition to the mod logger, with size-based rotation and a
 * file-count retention limit (config {@code audit.*}, read at use time
 * — the #47 pattern). A bounded in-memory ring backs the admin query
 * row (§25.3 "queryable by an admin command"; §19.5), so the query
 * never rescans rotated files.
 *
 * <p>Records never carry block-entity payloads or chat content
 * (§25.3 + AGENTS L87) — {@link OpAudit} owns the field list, this
 * class only appends, retains, rotates and purges. {@link #purge}
 * implements §25.4: one player's history and audit entries are removed
 * together on an admin request (the command wires both halves).
 *
 * <p>Server thread only (hard rule 3): single writer, no locking —
 * every record site is a decision point on the server thread, never an
 * inner loop (L87). A write failure degrades to one logger warning and
 * the ring keeps the record: an audit-file problem must never break an
 * op.
 */
final class AuditLog {

    /** Audit file name under the server's logs directory (§25.3). */
    static final String FILE_NAME = "delta-audit.log";

    /**
     * Production instance: the path and every knob resolve lazily on
     * first use, so class loading never touches FMLPaths or config.
     * Package-visible non-final for the test pin/restore pattern
     * (the DeltaClaims.spawnEnabled convention, #145) — production code
     * never assigns.
     */
    static AuditLog INSTANCE = new AuditLog(
            () -> FMLPaths.GAMEDIR.get().resolve("logs"),
            () -> DeltaConfig.AUDIT_MAX_FILE_BYTES.getAsInt(),
            () -> DeltaConfig.AUDIT_MAX_FILES.getAsInt(),
            () -> DeltaConfig.AUDIT_QUERY_WINDOW.getAsInt());

    private final Supplier<Path> dir;
    private final IntSupplier maxFileBytes;
    private final IntSupplier maxFiles;
    private final IntSupplier queryWindow;

    /** Newest-last ring of the most recent records — the admin query view. */
    private final ArrayDeque<String> ring = new ArrayDeque<>();

    private BufferedWriter writer;
    private long writtenBytes;
    private boolean warnedWriteFailure;

    AuditLog(Supplier<Path> dir, IntSupplier maxFileBytes, IntSupplier maxFiles,
            IntSupplier queryWindow) {
        this.dir = dir;
        this.maxFileBytes = maxFileBytes;
        this.maxFiles = maxFiles;
        this.queryWindow = queryWindow;
    }

    /** The current audit file — not necessarily present until the first record. */
    Path file() {
        return dir.get().resolve(FILE_NAME);
    }

    /**
     * Appends one record: UTC ISO-8601 timestamp prefix (§25.3 field
     * notes), ring insert with window trim, then the file append under
     * the rotation check.
     */
    void record(String body) {
        String line = DateTimeFormatter.ISO_INSTANT.format(Instant.now()) + " " + body;
        ring.addLast(line);
        int window = Math.max(1, queryWindow.getAsInt());
        while (ring.size() > window) {
            ring.removeFirst();
        }
        appendToFile(line);
    }

    /** The newest {@code n} records, oldest first — the admin query view. */
    List<String> recent(int n) {
        if (n <= 0 || ring.isEmpty()) {
            return List.of();
        }
        List<String> all = List.copyOf(ring);
        int take = Math.min(n, all.size());
        // Query path, not a hot path: the copy is bounded by the window.
        return List.copyOf(all.subList(all.size() - take, all.size()));
    }

    /**
     * §25.4 purge: drops every record whose actor matches
     * {@code "actor=" + actorToken + " ("} — from the queryable ring
     * AND from every file of the rotation family (a purge that left
     * rotated copies behind would not be a purge). Returns how many
     * ring records were removed; the file rewrite is best-effort — a
     * failure warns once and the ring purge stands.
     */
    int purge(String actorToken) {
        String marker = "actor=" + actorToken + " (";
        int removed = 0;
        for (Iterator<String> it = ring.iterator(); it.hasNext(); ) {
            if (it.next().contains(marker)) {
                it.remove();
                removed++;
            }
        }
        purgeFiles(marker);
        return removed;
    }

    private void purgeFiles(String marker) {
        closeWriter();
        Path current = file();
        try {
            if (Files.exists(current)) {
                rewriteMinus(current, marker);
            }
            int keep = Math.max(1, maxFiles.getAsInt());
            for (int i = 1; i < keep; i++) {
                Path rotated = current.resolveSibling(FILE_NAME + "." + i);
                if (Files.exists(rotated)) {
                    rewriteMinus(rotated, marker);
                }
            }
            writtenBytes = Files.exists(current) ? Files.size(current) : 0L;
        } catch (IOException e) {
            warnWriteFailure("purge", e);
        }
    }

    private void rewriteMinus(Path path, String marker) throws IOException {
        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        List<String> kept = new ArrayList<>(lines.size());
        for (String line : lines) {
            if (!line.contains(marker)) {
                kept.add(line);
            }
        }
        Files.write(path, kept, StandardCharsets.UTF_8);
    }

    private void appendToFile(String line) {
        try {
            Path path = file();
            Files.createDirectories(path.getParent());
            if (writer == null) {
                writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                writtenBytes = Files.exists(path) ? Files.size(path) : 0L;
            }
            // +1 for the newline; a single record larger than the whole
            // threshold is still written (rotation drops nothing the
            // record itself needs).
            long lineBytes = line.getBytes(StandardCharsets.UTF_8).length + 1L;
            if (writtenBytes > 0
                    && writtenBytes + lineBytes > Math.max(1, maxFileBytes.getAsInt())) {
                rotate(path);
                // rotate closed the writer and deleted the current file:
                // open a fresh one so the record still lands (rotate
                // zeroed writtenBytes; the file is new below).
                writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            writer.write(line);
            writer.newLine();
            writer.flush(); // durability: the audit trail is written as it happens
            writtenBytes += lineBytes;
        } catch (IOException e) {
            warnWriteFailure("record", e);
        }
    }

    /**
     * Size-based rotation (§25.3): the family shifts so the current
     * file becomes {@code .1}, older ones step up, and anything past
     * {@code audit.max_files} total (current + rotated — the retention
     * limit) is deleted. {@code max_files = 1} keeps no rotation: the
     * overflowed file is dropped.
     */
    private void rotate(Path current) throws IOException {
        closeWriter();
        int keep = Math.max(1, maxFiles.getAsInt());
        for (int i = keep - 1; i >= 1; i--) {
            Path from = i == 1 ? current : current.resolveSibling(FILE_NAME + "." + (i - 1));
            Path to = current.resolveSibling(FILE_NAME + "." + i);
            if (Files.exists(from)) {
                Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        Files.deleteIfExists(current);
        writtenBytes = 0L;
    }

    private void closeWriter() {
        if (writer != null) {
            try {
                writer.close();
            } catch (IOException e) {
                DeltaMod.LOGGER.debug("Delta audit log writer close failed", e);
            }
            writer = null;
        }
    }

    private void warnWriteFailure(String what, IOException e) {
        closeWriter();
        if (!warnedWriteFailure) {
            warnedWriteFailure = true;
            DeltaMod.LOGGER.warn("Delta audit log " + what + " failed (further failures "
                    + "silent, records stay in the query ring): " + file(), e);
        }
    }
}
