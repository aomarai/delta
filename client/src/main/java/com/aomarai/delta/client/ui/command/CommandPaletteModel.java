package com.aomarai.delta.client.ui.command;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The command palette model (#163 UI3b, §32.2 "a searchable command
 * palette connects the two", §32.3 :4500 "Command palette Ctrl+K —
 * Search anything"). Pure data: the screen resolves translation keys
 * and live shortcut displays into pre-resolved strings at index build
 * time (§22.7 stays in the game-facing layer), so this class has zero
 * MC imports and the draw path allocates nothing (L74).
 *
 * <p>Entries are one flat index (tool selects, menu rows, keybind
 * actions, panel toggles — all of which activate through the screen's
 * action router). The search matches the LABEL and the DESCRIPTION
 * text and falls back to the action id; the ranking is
 *
 * <ol>
 *   <li>label prefix,</li>
 *   <li>label substring,</li>
 *   <li>description prefix,</li>
 *   <li>description substring,</li>
 *   <li>id substring (catch-all — e.g. {@code ui.tool.fill}).</li>
 * </ol>
 *
 * <p>stable within a tier (index order — the registration order the
 * user sees in menus and the rail). The ranked result is cached until
 * the query changes: a keystroke recomputes once, the draw path never
 * rebuilds.
 */
public final class CommandPaletteModel {

    /**
     * One index entry. {@code label} is resolved display text;
     * {@code description} (the entry's purpose, §32.9 item 7) and
     * {@code shortcut} (the live bind display, §32.4) are nullable —
     * empty strings normalize to null.
     */
    public record Entry(String id, String label, String description,
            String shortcut) {
        public Entry {
            if (id == null || id.isEmpty()) {
                throw new IllegalArgumentException("entry id");
            }
            if (label == null || label.isEmpty()) {
                throw new IllegalArgumentException("entry label for " + id);
            }
            if (description != null && description.isEmpty()) {
                description = null;
            }
            if (shortcut != null && shortcut.isEmpty()) {
                shortcut = null;
            }
        }
    }

    private final List<Entry> all;
    private String query = "";
    private int selection;
    private List<Entry> cachedResults;

    public CommandPaletteModel(List<Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            throw new IllegalArgumentException("palette needs entries");
        }
        all = List.copyOf(entries);
    }

    /** The full index in registration order. */
    public List<Entry> all() {
        return all;
    }

    public String query() {
        return query;
    }

    /** Replace the query; resets the selection and invalidates results. */
    public void setSearch(String q) {
        query = q == null ? "" : q;
        cachedResults = null;
        selection = 0;
    }

    /** The ranked results for the current query (cached). */
    public List<Entry> results() {
        if (cachedResults == null) {
            cachedResults = rank(all, query);
        }
        return cachedResults;
    }

    public int selection() {
        return selection;
    }

    /** Clamp {@code i} into the results (out-of-range → nearest edge). */
    public void setSelection(int i) {
        selection = clamp(i, 0, Math.max(0, results().size() - 1));
    }

    /** Walk the selection by {@code delta}, wrapping both ends. */
    public void moveSelection(int delta) {
        int n = results().size();
        if (n == 0) {
            selection = 0;
            return;
        }
        selection = Math.floorMod(selection + delta, n);
    }

    /** The selected entry, or null when nothing matches. */
    public Entry selected() {
        List<Entry> rows = results();
        if (rows.isEmpty()) {
            return null;
        }
        return rows.get(clamp(selection, 0, rows.size() - 1));
    }

    /**
     * Rank {@code entries} against {@code query}: tier by tier per the
     * class javadoc, stable within a tier, non-matches dropped. An
     * empty query returns the whole index in order.
     */
    static List<Entry> rank(List<Entry> entries, String query) {
        String q = query == null ? "" : query.toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return List.copyOf(entries);
        }
        List<Entry> out = new ArrayList<>(entries.size());
        for (Entry e : entries) {
            if (tierOf(e, q) > 0) {
                out.add(e);
            }
        }
        out.sort(Comparator.comparingInt(e -> tierOf(e, q)));
        return List.copyOf(out);
    }

    /** The match tier (1 best … 5 worst), 0 when the entry drops out. */
    static int tierOf(Entry e, String lowerQuery) {
        String label = e.label().toLowerCase(Locale.ROOT);
        if (label.startsWith(lowerQuery)) {
            return 1;
        }
        if (label.contains(lowerQuery)) {
            return 2;
        }
        String description = e.description();
        if (description != null) {
            String desc = description.toLowerCase(Locale.ROOT);
            if (desc.startsWith(lowerQuery)) {
                return 3;
            }
            if (desc.contains(lowerQuery)) {
                return 4;
            }
        }
        if (e.id().toLowerCase(Locale.ROOT).contains(lowerQuery)) {
            return 5;
        }
        return 0;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
