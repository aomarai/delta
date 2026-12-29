package com.aomarai.delta.server;

import com.aomarai.delta.core.HistoryBuffer;
import com.aomarai.delta.core.HistoryEntryLike;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/**
 * Disk persistence for edit history (M15, #279): a crash-safe journaled
 * store in a per-history folder. Layout:
 *
 * <ul>
 *   <li>{@code position} — 8 bytes: int position, int size.</li>
 *   <li>{@code entry<N>.hist} — one entry, length-prefixed payload.</li>
 *   <li>{@code chunk<N>.hist} — 16 consecutive entries, length-prefixed
 *       each, written once a chunk fills.</li>
 *   <li>{@code buffer.hist} — staging file for a pending push.</li>
 *   <li>{@code transaction} — journal record: int magic, long CRC32 over
 *       the payload, then a byte type (0 = push, 1 = set position,
 *       2 = clear) and its arguments. A pending journal is replayed
 *       before any other work, so a crash mid-write loses nothing.</li>
 * </ul>
 *
 * <p>Entries are opaque payloads: the caller serializes a
 * {@code HistoryEntry} (metadata + buffer bytes) and this store keeps
 * the bytes. Delta history is open-source and unconditionally
 * available — there is no license gate, no remote check, no telemetry;
 * loading never contacts any server.
 *
 * <p>All methods are serialized on one {@link ReentrantLock}; file moves
 * use atomic rename where the platform supports it, with a bounded
 * retry on access-denied (origin: observed 2 attempts, 50 ms apart).
 * Server thread only (hard rule 3).
 */
public final class HistoryIO {

    /** Journal magic (Delta format version 1). */
    public static final int TRANSACTION_MAGIC = 0xD01A_0001;

    /** Maximum entry payload accepted before allocation (origin: observed 2 GB decompressed cap). */
    public static final int MAX_ENTRY_BYTES = 200_000_000;

    /** Entries per chunk file. */
    public static final int CHUNK_ENTRIES = 16;

    /** Format version for {@code position} handling. */
    public static final int FORMAT_VERSION = 1;

    private static final Lock lock = new ReentrantLock();
    private static final Pattern HISTORY_FILE_PATTERN = Pattern.compile("(entry|chunk)(\\d+)\\.hist");
    private static final String ENTRY_PREFIX = "entry";
    private static final String CHUNK_PREFIX = "chunk";
    private static final int RETRY_ACCESS_DENIED_COUNT = 2;

    private static volatile Consumer<String> warningHandler = System.err::println;

    private HistoryIO() {}

    /** Set the warning sink (tests, audit log). Default: stderr. */
    public static void setWarningHandler(Consumer<String> handler) {
        warningHandler = handler;
    }

    /** One persisted entry: opaque payload plus undo/redo modifier bits. */
    public record StoredHistoryEntry(byte[] payload, int modifiers) implements HistoryEntryLike {
        @Override
        public long bytes() {
            return payload.length;
        }
    }

    /** Load a history folder, replaying any pending journal first. Missing entries become dummy markers. */
    public static HistoryBuffer<StoredHistoryEntry> loadHistory(Path historyFolder) {
        lock.lock();
        try {
            if (!Files.exists(historyFolder)) {
                return new HistoryBuffer<>();
            }
            Files.createDirectories(historyFolder);
            completePendingTransaction(historyFolder);
            int position = -1;
            int size = 0;
            boolean positionMissing = true;
            Path positionPath = historyFolder.resolve("position");
            if (Files.exists(positionPath)) {
                try (SeekableByteChannel in = Files.newByteChannel(positionPath, StandardOpenOption.READ)) {
                    ByteBuffer buffer = ByteBuffer.allocateDirect(8);
                    in.read(buffer);
                    buffer.flip();
                    position = buffer.getInt();
                    size = buffer.getInt();
                    if (position < -1 || size < 0) {
                        position = -1;
                        size = 0;
                    } else {
                        positionMissing = false;
                    }
                } catch (IOException ignored) {
                    // Corrupt position file: fall through to recovery below.
                }
            }
            var entriesByIndex = new java.util.HashMap<Integer, StoredHistoryEntry>();
            int maximumIndexFound = -1;
            for (HistoryFile file : listHistoryFiles(historyFolder)) {
                if (file.isChunk()) {
                    int maxPosition = file.index() * CHUNK_ENTRIES + CHUNK_ENTRIES - 1;
                    if (maxPosition >= size) {
                        if (!positionMissing) {
                            continue;
                        }
                        size = maxPosition + 1;
                    }
                    maximumIndexFound = Math.max(maximumIndexFound, maxPosition);
                    try {
                        byte[] raw = Files.readAllBytes(file.path());
                        if (raw.length > MAX_ENTRY_BYTES) {
                            throw new IOException("chunk file exceeds entry cap");
                        }
                        DataInputStream in = new DataInputStream(new java.io.ByteArrayInputStream(raw));
                        for (int i = 0; i < CHUNK_ENTRIES; i++) {
                            int globalIndex = file.index() * CHUNK_ENTRIES + i;
                            if (!positionMissing && globalIndex >= size) {
                                break;
                            }
                            int len = in.readInt();
                            if (len < 0 || len > MAX_ENTRY_BYTES) {
                                throw new IOException("bad entry length: " + len);
                            }
                            byte[] payload = new byte[len];
                            in.readFully(payload);
                            entriesByIndex.put(globalIndex, new StoredHistoryEntry(payload, 0));
                        }
                    } catch (IOException e) {
                        Path corrupt = historyFolder.resolve(CHUNK_PREFIX + file.index() + ".hist.corrupt");
                        warningHandler.accept("HistoryIO: failed to load chunk " + file.path() + ": " + e);
                        retryOnAccessDenied(() -> {
                            Files.move(file.path(), corrupt, StandardCopyOption.REPLACE_EXISTING);
                            return null;
                        });
                    }
                } else {
                    if (file.index() >= size) {
                        if (!positionMissing) {
                            continue;
                        }
                        size = file.index() + 1;
                    }
                    maximumIndexFound = Math.max(maximumIndexFound, file.index());
                    try {
                        byte[] raw = Files.readAllBytes(file.path());
                        DataInputStream in = new DataInputStream(new java.io.ByteArrayInputStream(raw));
                        int len = in.readInt();
                        if (len < 0 || len > MAX_ENTRY_BYTES) {
                            throw new IOException("bad entry length: " + len);
                        }
                        byte[] payload = new byte[len];
                        in.readFully(payload);
                        entriesByIndex.put(file.index(), new StoredHistoryEntry(payload, 0));
                    } catch (IOException e) {
                        warningHandler.accept("HistoryIO: failed to load entry " + file.path() + ": " + e);
                    }
                }
            }
            if (maximumIndexFound < 0) {
                return new HistoryBuffer<>();
            }
            List<Integer> missing = new ArrayList<>();
            size = Math.min(size, maximumIndexFound + CHUNK_ENTRIES * 8);
            HistoryBuffer<StoredHistoryEntry> buffer = new HistoryBuffer<>();
            for (int i = 0; i < size; i++) {
                StoredHistoryEntry entry = entriesByIndex.get(i);
                if (entry == null) {
                    missing.add(i);
                    buffer.push(new StoredHistoryEntry(new byte[0], 0));
                    continue;
                }
                buffer.push(entry);
            }
            if (positionMissing) {
                warningHandler.accept("HistoryIO: position file missing or corrupt; recovered " + size + " entries");
            }
            if (!missing.isEmpty()) {
                warningHandler.accept("HistoryIO: " + missing.size() + " history entr(ies) missing: " + missing);
            }
            // Position is applied by the caller via setPosition after load;
            // the buffer tip is the last entry by construction.
            return buffer;
        } catch (IOException e) {
            warningHandler.accept("HistoryIO: load failed: " + e);
            return new HistoryBuffer<>();
        } finally {
            lock.unlock();
        }
    }

    /** Persist one entry at {@code position}, journaled. */
    public static void pushEntry(Path historyFolder, byte[] payload, int position, int oldSize) {
        if (payload.length > MAX_ENTRY_BYTES) {
            throw new IllegalArgumentException("entry exceeds cap: " + payload.length);
        }
        lock.lock();
        try {
            prepareFolder(historyFolder);
            completePendingTransaction(historyFolder);
            byte[] framed = frame(payload);
            try (SeekableByteChannel out = Files.newByteChannel(historyFolder.resolve("buffer.hist"),
                    StandardOpenOption.WRITE, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.SYNC)) {
                out.write(ByteBuffer.wrap(framed));
            }
            writeAndBeginTransaction(historyFolder, out -> {
                out.writeByte(0);
                out.writeInt(position);
            });
            doPushEntry(historyFolder, position);
            endTransaction(historyFolder);
        } catch (IOException e) {
            warningHandler.accept("HistoryIO: push failed: " + e);
        } finally {
            lock.unlock();
        }
    }

    /** Move the history pointer (journaled). */
    public static void setPosition(Path historyFolder, int position, int size) {
        lock.lock();
        try {
            prepareFolder(historyFolder);
            completePendingTransaction(historyFolder);
            writeAndBeginTransaction(historyFolder, out -> {
                out.writeByte(1);
                out.writeInt(position);
                out.writeInt(size);
            });
            doSetPosition(historyFolder, position, size, true);
            endTransaction(historyFolder);
        } catch (IOException e) {
            warningHandler.accept("HistoryIO: setPosition failed: " + e);
        } finally {
            lock.unlock();
        }
    }

    /** Clear all entries (journaled). */
    public static void clear(Path historyFolder) {
        lock.lock();
        try {
            if (!Files.exists(historyFolder)) {
                return;
            }
            prepareFolder(historyFolder);
            completePendingTransaction(historyFolder);
            writeAndBeginTransaction(historyFolder, out -> out.writeByte(2));
            doClear(historyFolder);
            endTransaction(historyFolder);
        } catch (IOException e) {
            warningHandler.accept("HistoryIO: clear failed: " + e);
        } finally {
            lock.unlock();
        }
    }

    private static void prepareFolder(Path historyFolder) throws IOException {
        if (!Files.isDirectory(historyFolder)) {
            Files.deleteIfExists(historyFolder);
        }
        Files.createDirectories(historyFolder);
    }

    private static byte[] frame(byte[] payload) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(payload.length + 4);
        DataOutputStream out = new DataOutputStream(baos);
        out.writeInt(payload.length);
        out.write(payload);
        out.flush();
        return baos.toByteArray();
    }

    private static void doPushEntry(Path historyFolder, int position) throws IOException {
        int chunk = position / CHUNK_ENTRIES;
        int minPosition = chunk * CHUNK_ENTRIES;
        int positionWithinChunk = position - minPosition;
        Path chunkFile = historyFolder.resolve(CHUNK_PREFIX + chunk + ".hist");
        if (Files.exists(chunkFile)) {
            // Unpack the chunk, keep entries up to the new position.
            byte[] raw = Files.readAllBytes(chunkFile);
            DataInputStream in = new DataInputStream(new java.io.ByteArrayInputStream(raw));
            for (int i = 0; i <= positionWithinChunk && in.available() > 0; i++) {
                int len = in.readInt();
                byte[] payload = new byte[len];
                in.readFully(payload);
                Files.write(historyFolder.resolve(ENTRY_PREFIX + (minPosition + i) + ".hist"), frame(payload),
                        StandardOpenOption.WRITE, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.SYNC);
            }
            retryOnAccessDenied(() -> {
                Files.deleteIfExists(chunkFile);
                return null;
            });
        }
        Path bufferPath = historyFolder.resolve("buffer.hist");
        if (Files.exists(bufferPath)) {
            Path entryPath = historyFolder.resolve(ENTRY_PREFIX + position + ".hist");
            retryOnAccessDenied(() -> {
                Files.move(bufferPath, entryPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return null;
            });
        }
        doSetPosition(historyFolder, position, position + 1, false);
        // Prune entries beyond the new tip.
        for (HistoryFile file : listHistoryFiles(historyFolder)) {
            if (file.isChunk()) {
                if (file.index() <= position / CHUNK_ENTRIES) {
                    continue;
                }
            } else if (file.index() <= position) {
                continue;
            }
            retryOnAccessDenied(() -> {
                Files.deleteIfExists(file.path());
                return null;
            });
        }
        if (positionWithinChunk == CHUNK_ENTRIES - 1) {
            // Chunk full: pack the 16 entry files into one chunk file.
            ByteArrayOutputStream packed = new ByteArrayOutputStream();
            for (int e = minPosition; e < minPosition + CHUNK_ENTRIES; e++) {
                Path entryPath = historyFolder.resolve(ENTRY_PREFIX + e + ".hist");
                if (!Files.exists(entryPath)) {
                    return;
                }
                packed.write(Files.readAllBytes(entryPath));
            }
            Files.write(chunkFile, packed.toByteArray(), StandardOpenOption.WRITE, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.SYNC);
            for (int e = minPosition; e < minPosition + CHUNK_ENTRIES; e++) {
                Files.deleteIfExists(historyFolder.resolve(ENTRY_PREFIX + e + ".hist"));
            }
        }
    }

    private static void doSetPosition(Path historyFolder, int position, int size, boolean tryLoadSize)
            throws IOException {
        if (tryLoadSize && Files.exists(historyFolder.resolve("position"))) {
            try (SeekableByteChannel in = Files.newByteChannel(historyFolder.resolve("position"), StandardOpenOption.READ)) {
                ByteBuffer buffer = ByteBuffer.allocateDirect(8);
                in.read(buffer);
                buffer.flip();
                buffer.getInt();
                int oldSize = buffer.getInt();
                if (oldSize >= 0) {
                    size = Math.min(size, oldSize);
                }
            } catch (IOException ignored) {
                // Fall through with the requested size.
            }
        }
        size = Math.max(0, size);
        position = Math.max(-1, Math.min(size - 1, position));
        Path newPositionPath = historyFolder.resolve("position.new");
        byte[] bytes = new byte[8];
        ByteBuffer.wrap(bytes).putInt(position).putInt(size);
        Files.write(newPositionPath, bytes, StandardOpenOption.WRITE, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.SYNC);
        retryOnAccessDenied(() -> {
            Files.move(newPositionPath, historyFolder.resolve("position"),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return null;
        });
    }

    private static void doClear(Path historyFolder) throws IOException {
        doSetPosition(historyFolder, -1, 0, false);
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(historyFolder)) {
            for (Path path : stream) {
                String name = path.getFileName().toString();
                if (Files.isDirectory(path) || name.equals("transaction") || name.equals("position")) {
                    continue;
                }
                retryOnAccessDenied(() -> {
                    Files.deleteIfExists(path);
                    return null;
                });
            }
        }
        retryOnAccessDenied(() -> {
            Files.deleteIfExists(historyFolder.resolve("position"));
            return null;
        });
    }

    private static void completePendingTransaction(Path historyFolder) throws IOException {
        Path path = historyFolder.resolve("transaction");
        if (Files.exists(path)) {
            byte[] bytes = Files.readAllBytes(path);
            try {
                processPendingTransaction(historyFolder, bytes);
            } catch (IOException | RuntimeException e) {
                warningHandler.accept("HistoryIO: failed to replay pending transaction: " + e);
            }
            retryOnAccessDenied(() -> {
                Files.deleteIfExists(path);
                return null;
            });
        }
        retryOnAccessDenied(() -> {
            Files.deleteIfExists(historyFolder.resolve("buffer.hist"));
            return null;
        });
    }

    private static void processPendingTransaction(Path historyFolder, byte[] bytes) throws IOException {
        DataInputStream in = new DataInputStream(new java.io.ByteArrayInputStream(bytes));
        int magic = in.readInt();
        if (magic != TRANSACTION_MAGIC) {
            throw new IOException("wrong journal magic: " + Integer.toHexString(magic));
        }
        long checksum = in.readLong();
        byte[] payload = in.readAllBytes();
        CRC32 crc = new CRC32();
        crc.update(payload);
        if (crc.getValue() != checksum) {
            throw new IOException("journal checksum mismatch");
        }
        DataInputStream payloadIn = new DataInputStream(new java.io.ByteArrayInputStream(payload));
        byte type = payloadIn.readByte();
        switch (type) {
            case 0 -> doPushEntry(historyFolder, payloadIn.readInt());
            case 1 -> doSetPosition(historyFolder, payloadIn.readInt(), payloadIn.readInt(), true);
            case 2 -> doClear(historyFolder);
            default -> throw new IOException("unknown journal type: " + type);
        }
    }

    @FunctionalInterface
    private interface JournalWriter {
        void write(DataOutputStream out) throws IOException;
    }

    private static void writeAndBeginTransaction(Path historyFolder, JournalWriter writer) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream payloadOut = new DataOutputStream(baos);
        writer.write(payloadOut);
        payloadOut.flush();
        byte[] payload = baos.toByteArray();
        CRC32 crc = new CRC32();
        crc.update(payload);
        ByteArrayOutputStream framed = new ByteArrayOutputStream(16 + payload.length);
        DataOutputStream out = new DataOutputStream(framed);
        out.writeInt(TRANSACTION_MAGIC);
        out.writeLong(crc.getValue());
        out.write(payload);
        out.flush();
        try (SeekableByteChannel channel = Files.newByteChannel(historyFolder.resolve("transaction"),
                StandardOpenOption.WRITE, StandardOpenOption.CREATE_NEW, StandardOpenOption.SYNC)) {
            channel.write(ByteBuffer.wrap(framed.toByteArray()));
        }
    }

    private static void endTransaction(Path historyFolder) throws IOException {
        retryOnAccessDenied(() -> {
            Files.deleteIfExists(historyFolder.resolve("transaction"));
            return null;
        });
    }

    private static List<HistoryFile> listHistoryFiles(Path path) throws IOException {
        List<HistoryFile> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(path)) {
            for (Path subpath : stream) {
                Matcher matcher = HISTORY_FILE_PATTERN.matcher(subpath.getFileName().toString());
                if (!matcher.matches()) {
                    continue;
                }
                int index;
                try {
                    index = Integer.parseInt(matcher.group(2));
                } catch (NumberFormatException ignored) {
                    continue;
                }
                if (index < 0) {
                    continue;
                }
                files.add(new HistoryFile(subpath, matcher.group(1).equals(CHUNK_PREFIX), index));
            }
        }
        return files;
    }

    private static void retryOnAccessDenied(java.util.concurrent.Callable<Void> callable) throws IOException {
        for (int i = 0; i < RETRY_ACCESS_DENIED_COUNT; i++) {
            try {
                callable.call();
                return;
            } catch (AccessDeniedException ignored) {
                try {
                    Thread.sleep(50L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            } catch (Exception e) {
                throw new IOException(e);
            }
        }
        try {
            callable.call();
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

    private record HistoryFile(Path path, boolean isChunk, int index) {}
}
