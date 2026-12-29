package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * The minimal shape a {@link HistoryBuffer} entry must have: a byte cost
 * for cap accounting and modifier bits for undo/redo gating. The core
 * {@link HistoryEntry} implements it; server-side records that carry
 * extra metadata (owner, dimension) implement it directly.
 */
@NullMarked
public interface HistoryEntryLike {

    /** Byte cost under the buffer's cap accounting. */
    long bytes();

    /** Modifier bits gating undo/redo (see {@link HistoryEntry}). */
    int modifiers();
}
