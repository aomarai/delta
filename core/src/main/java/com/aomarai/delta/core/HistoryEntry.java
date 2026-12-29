package com.aomarai.delta.core;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * One undoable edit: a forward buffer (what to apply) and a backward
 * buffer (what to restore), plus origin, description, byte cost, modifier
 * bits, and an optional side-effect operation. Buffers are opaque to the
 * history model — callers own their serialization (see
 * {@link #saveMeta} / {@link #loadMeta} for the versioned metadata).
 *
 * <p>Modifier bits gate undo/redo: {@link HistoryBuffer#undo} and
 * {@link HistoryBuffer#redo} only proceed when the entry carries every
 * required bit.
 */
@NullMarked
public record HistoryEntry<T>(T forwards, T backwards, long origin, String description,
        long bytes, int modifiers, @Nullable AdditionalUndoOperation additionalUndoOperation)
        implements HistoryEntryLike {

    /** Pasted edit. */
    public static final int PASTE = 1;
    /** Cut edit. */
    public static final int CUT = 2;
    /** Undo selects the edit's origin on backstep. */
    public static final int SELECT_ON_BACKSTEP = 4;
    /** May be undone from the in-game undo command. */
    public static final int CAN_BE_UNDONE_INGAME = 8;
    /** Void air is stored as empty when saving. */
    public static final int SAVE_WITH_VOID_AIR_AS_EMPTY = 16;
    /** Keep existing blocks where the forward buffer is empty. */
    public static final int KEEP_EXISTING = 65536;

    /** Metadata format version (never change the meaning of a field). */
    public static final int META_VERSION = 1;

    // Origin packing: vanilla BlockPos.asLong layout (26 bits X, 12 Y, 26 Z).
    public static long packOrigin(long x, long y, long z) {
        return ((x & 0x3FFFFFFL) << 38) | ((z & 0x3FFFFFFL) << 12) | (y & 0xFFFL);
    }

    public static long originX(long origin) {
        long v = (origin >> 38) & 0x3FFFFFFL;
        return v >= (1L << 25) ? v - (1L << 26) : v;
    }

    public static long originY(long origin) {
        long v = origin & 0xFFFL;
        return v >= (1L << 11) ? v - (1L << 12) : v;
    }

    public static long originZ(long origin) {
        long v = (origin >> 12) & 0x3FFFFFFL;
        return v >= (1L << 25) ? v - (1L << 26) : v;
    }

    /** Serialize metadata only (version, origin, description, bytes, modifiers). */
    public void saveMeta(DataOutput out) throws IOException {
        out.writeInt(META_VERSION);
        out.writeLong(origin);
        out.writeUTF(description);
        out.writeLong(bytes);
        out.writeInt(modifiers);
    }

    /** Read metadata; buffers are supplied by the caller. */
    public static <T> HistoryEntry<T> loadMeta(DataInput in, T forwards, T backwards,
            @Nullable AdditionalUndoOperation additionalUndoOperation) throws IOException {
        int version = in.readInt();
        if (version != META_VERSION) {
            throw new IOException("unsupported history-entry metadata version: " + version);
        }
        long origin = in.readLong();
        String description = in.readUTF();
        long bytes = in.readLong();
        int modifiers = in.readInt();
        return new HistoryEntry<>(forwards, backwards, origin, description, bytes,
                modifiers, additionalUndoOperation);
    }
}
