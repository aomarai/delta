package com.aomarai.delta.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import org.jspecify.annotations.NullMarked;

/**
 * A forwards/backwards history buffer (M10, #222). Entries are appended
 * with {@link #push}; {@link #pushOrMergeIf} coalesces a drag gesture
 * into one entry. A position pointer marks how many entries are
 * currently applied: {@link #undo} steps it back, {@link #redo} steps
 * it forward, both gated by modifier bits. Pushing after an undo
 * truncates the redo tail — the standard undo-buffer rule.
 *
 * <p>Byte accounting is incremental ({@link #totalBytes}); callers
 * enforce caps with {@link #evictOldest} before allocation. The buffer
 * is single-threaded (server thread for server use, render thread for
 * client use) — no locking.
 */
@NullMarked
public final class HistoryBuffer<E extends HistoryEntryLike> {

    private final ArrayList<E> entries = new ArrayList<>();
    /** Number of entries currently applied (undo pointer). */
    private int position = 0;
    private long totalBytes = 0;

    /**
     * Append an entry, truncating any redo tail first. The new entry
     * becomes the applied tip.
     */
    public void push(E entry) {
        Objects.requireNonNull(entry, "entry");
        while (entries.size() > position) {
            totalBytes -= entries.remove(entries.size() - 1).bytes();
        }
        entries.add(entry);
        totalBytes += entry.bytes();
        position = entries.size();
    }

    /**
     * Coalesce a drag gesture: if the tip entry merges with the new one
     * (per {@code merge}), replace it in place and return {@code true};
     * otherwise push normally and return {@code false}.
     */
    public boolean pushOrMergeIf(E entry, BiPredicate<E, E> merge) {
        Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(merge, "merge");
        if (entries.isEmpty() || position != entries.size()) {
            push(entry);
            return false;
        }
        E tip = entries.get(entries.size() - 1);
        if (!merge.test(tip, entry)) {
            push(entry);
            return false;
        }
        totalBytes += entry.bytes() - tip.bytes();
        entries.set(entries.size() - 1, entry);
        return true;
    }

    /** True when undo is possible and the tip entry carries every required modifier bit. */
    public boolean canUndo(int requiredModifiers) {
        return position > 0
                && ((entries.get(position - 1).modifiers() & requiredModifiers) == requiredModifiers);
    }

    /** True when redo is possible and the next entry carries every required modifier bit. */
    public boolean canRedo(int requiredModifiers) {
        return position < entries.size()
                && ((entries.get(position).modifiers() & requiredModifiers) == requiredModifiers);
    }

    /**
     * Step the pointer back one entry and return it. Empty when the
     * pointer is at the base or the entry lacks a required modifier bit.
     */
    public Optional<E> undo(int requiredModifiers) {
        if (!canUndo(requiredModifiers)) {
            return Optional.empty();
        }
        position--;
        return Optional.of(entries.get(position));
    }

    /** Step the pointer forward one entry and return it. */
    public Optional<E> redo(int requiredModifiers) {
        if (!canRedo(requiredModifiers)) {
            return Optional.empty();
        }
        E entry = entries.get(position);
        position++;
        return Optional.of(entry);
    }

    /** Entry at {@code index} (0 = oldest). */
    public E get(int index) {
        return entries.get(index);
    }

    public int size() {
        return entries.size();
    }

    public int position() {
        return position;
    }

    public long totalBytes() {
        return totalBytes;
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /** Oldest-first snapshot. */
    public List<E> entries() {
        return List.copyOf(entries);
    }

    /** Newest-first peek of up to {@code n} entries (never removes). */
    public List<E> newest(int n) {
        if (n <= 0 || entries.isEmpty()) {
            return List.of();
        }
        int take = Math.min(n, entries.size());
        List<E> out = new ArrayList<>(take);
        for (int i = entries.size() - 1; i >= entries.size() - take; i--) {
            out.add(entries.get(i));
        }
        return List.copyOf(out);
    }

    /**
     * Remove and return the oldest entry (cap eviction). Adjusts the
     * pointer so the applied tip stays the same entry.
     */
    public Optional<E> evictOldest() {
        if (entries.isEmpty()) {
            return Optional.empty();
        }
        E removed = entries.remove(0);
        totalBytes -= removed.bytes();
        if (position > 0) {
            position--;
        }
        return Optional.of(removed);
    }

    /** Remove the first entry matching {@code predicate}; true when one was removed. */
    public boolean removeBy(Predicate<E> predicate) {
        for (int i = 0; i < entries.size(); i++) {
            if (predicate.test(entries.get(i))) {
                E removed = entries.remove(i);
                totalBytes -= removed.bytes();
                if (i < position) {
                    position--;
                }
                return true;
            }
        }
        return false;
    }

    public void clear() {
        entries.clear();
        position = 0;
        totalBytes = 0;
    }
}
