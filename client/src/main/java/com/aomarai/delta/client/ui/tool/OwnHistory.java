package com.aomarai.delta.client.ui.tool;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The client's own-session edit history (#151, §22.2 undo/redo rows,
 * §32.7 History panel): entries recorded at CLIENT submission time, not
 * mirrored from the server's {@code HistoryStore} (package-private,
 * admin-only surface — no new payload, README decision 4). The server
 * records its own entries with synthetic request ids that never travel
 * (§8.1), so correlation is by the client's own ids:
 *
 * <ul>
 *   <li>{@link #add} at C2S submission (the screen registers the op's
 *       client requestId + verb label);</li>
 *   <li>{@link #markCompleted} fills the real block count from the
 *       server's completed record;</li>
 *   <li>{@link #popNewest} on an undo completion — the status line names
 *       the popped entry's verb (§32.6:4255-4256 "Undid: Fill 12,480
 *       blocks"). Single-client assumption: the client pops its own
 *       newest non-undone entry per {@code /edit undo}.</li>
 * </ul>
 *
 * <p>Redo is M9 (§22.2): the UI renders it disabled-with-reason until
 * then; this model keeps no undone-entry tombstones.
 */
public final class OwnHistory {

    /** UI bound on the panel list; overflow drops the oldest entry. */
    public static final int MAX_ENTRIES = 64;

    /**
     * One recorded submission. {@code actualBlocks} is -1 until the
     * server's completed record arrives (the estimate is the client's,
     * the count is the server's — §hard rule 4).
     */
    public record Entry(long requestId, String labelKey, long estimatedBlocks,
            long actualBlocks, long recordedMillis) {

        /** Sentinel: no completed record yet. */
        public static final long PENDING = -1L;

        public boolean completed() {
            return actualBlocks != PENDING;
        }
    }

    private final List<Entry> entries = new ArrayList<>();

    /** Record a client-submitted op (chronological append; cap-evict oldest). */
    public void add(long requestId, String labelKey, long estimatedBlocks) {
        entries.add(new Entry(requestId, labelKey, estimatedBlocks, Entry.PENDING,
                System.currentTimeMillis()));
        while (entries.size() > MAX_ENTRIES) {
            entries.remove(0);
        }
    }

    /**
     * Fill the real block count for a completed request.
     *
     * @return false when the request is unknown (command-channel
     *     synthetic ids never match a client registration)
     */
    public boolean markCompleted(long requestId, long actualBlocks) {
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            if (entry.requestId() == requestId) {
                entries.set(i, new Entry(entry.requestId(), entry.labelKey(),
                        entry.estimatedBlocks(), actualBlocks, entry.recordedMillis()));
                return true;
            }
        }
        return false;
    }

    /**
     * Remove and return the NEWEST entry (the undo target); empty when
     * nothing was recorded.
     */
    public Optional<Entry> popNewest() {
        if (entries.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(entries.remove(entries.size() - 1));
    }

    /** Newest-first view for the History panel (immutable). */
    public List<Entry> listNewestFirst() {
        List<Entry> out = new ArrayList<>(entries.size());
        for (int i = entries.size() - 1; i >= 0; i--) {
            out.add(entries.get(i));
        }
        return out;
    }

    public int size() {
        return entries.size();
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public void clear() {
        entries.clear();
    }
}
