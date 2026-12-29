package com.aomarai.delta.core;


/**
 * A side-effect operation attached to a {@link HistoryEntry}: run when the
 * entry is undone or redone, after the buffer itself is dispatched. Used
 * to restore tool state (selection, active tool) that the block buffer
 * does not capture. Pure Java — implementations live in client/server.
 */
@FunctionalInterface
public interface AdditionalUndoOperation {
    void apply();
}
