package com.aomarai.delta.core;

import java.util.ArrayDeque;
import java.util.Deque;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Selection history (M12, #233): an undo/redo stack of selection
 * snapshots. Each push records the previous selection so undo
 * restores it; capped at {@code maxEntries} (oldest dropped).
 */
@NullMarked
public final class SelectionHistory {

    private final Deque<PositionSet> undoStack = new ArrayDeque<>();
    private final Deque<PositionSet> redoStack = new ArrayDeque<>();
    private final int maxEntries;

    public SelectionHistory(int maxEntries) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be >= 1");
        }
        this.maxEntries = maxEntries;
    }

    /** Record a new selection; clears the redo stack. */
    public void push(PositionSet selection) {
        undoStack.addFirst(copy(selection));
        while (undoStack.size() > maxEntries) {
            undoStack.removeLast();
        }
        redoStack.clear();
    }

    /** Undo to the previous selection; null when the stack is empty. */
    public @Nullable PositionSet undo() {
        if (undoStack.isEmpty()) {
            return null;
        }
        redoStack.addFirst(undoStack.removeFirst());
        return undoStack.isEmpty() ? null : undoStack.peekFirst();
    }

    /** Redo the last undone selection; null when nothing to redo. */
    public @Nullable PositionSet redo() {
        if (redoStack.isEmpty()) {
            return null;
        }
        PositionSet next = redoStack.removeFirst();
        undoStack.addFirst(next);
        return next;
    }

    public boolean canUndo() {
        return undoStack.size() > 1;
    }

    public boolean canRedo() {
        return !redoStack.isEmpty();
    }

    private static PositionSet copy(PositionSet selection) {
        PositionSet out = new PositionSet();
        for (long k : selection.packedPositions()) {
            out.addPacked(k);
        }
        return out;
    }
}
