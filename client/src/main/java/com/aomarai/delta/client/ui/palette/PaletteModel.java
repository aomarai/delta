package com.aomarai.delta.client.ui.palette;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Panel-facing state of the block palette (§32.7 "Block palette:
 * Search, tags, favorites, recent blocks... eyedropper", design doc
 * lines 4270-4278): the query text, the active tag filter, favorites,
 * recents, and the composed results view. Pure state — the grid, the
 * text field and the eyedropper are widget concerns; caret position and
 * selection live in the TextFieldWidget, not here.
 *
 * <p>Composition rules for {@link #results()}:
 *
 * <ul>
 *   <li><b>Empty query:</b> favorites (insertion order), then recents
 *       (newest first) excluding ids already listed as favorites, then —
 *       only when a tag filter is set — tag-matching entries in index
 *       order, excluding duplicates. Capped at {@value #RESULTS_LIMIT}.</li>
 *   <li><b>Active query:</b> {@link PaletteIndex#search(String, int)}
 *       results only; when a tag filter is set the hits are narrowed to
 *       tag members (AND semantics). Favorites and recents are
 *       deliberately NOT prepended during an active query — the grid
 *       shows search hits, nothing else.</li>
 * </ul>
 *
 * <p>Favorites cap at {@value #FAVORITES_CAP} ids; adding beyond the cap
 * evicts the oldest (§32.7 favorites are a small, user-curated list).
 * Recents cap at {@value #RECENTS_CAP} ids, newest first (LRU: a
 * re-used id moves to the front instead of duplicating).
 *
 * <p>Not thread-safe: UI-thread state like the rest of the pure toolkit
 * layer. Every accessor returns an unmodifiable list.
 */
public final class PaletteModel {

    /** Results-view cap per §33.13 (the grid virtualizes beyond this). */
    public static final int RESULTS_LIMIT = 200;
    /** §32.7 favorites cap — oldest entries are evicted past this. */
    public static final int FAVORITES_CAP = 64;
    /** §32.7 recents cap — oldest entries are evicted past this. */
    public static final int RECENTS_CAP = 24;

    private final PaletteIndex index;
    private final PaletteSettings settings;

    private String query = "";
    private String tag;
    private final List<String> favorites = new ArrayList<>();
    private final List<String> recents = new ArrayList<>();
    private List<String> cachedTags;
    private String activeBlock;

    public PaletteModel(PaletteIndex index) {
        this(index, PaletteSettings.DEFAULT);
    }

    public PaletteModel(PaletteIndex index, PaletteSettings settings) {
        this.index = Objects.requireNonNull(index, "index");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /** The active block id, or null until one is picked. */
    public String activeBlock() {
        return activeBlock;
    }

    /** Pick a block: makes it active and records the use. */
    public void pickActiveBlock(String id) {
        Objects.requireNonNull(id, "id");
        activeBlock = id;
        recordUse(id);
    }

    /**
     * Sets the raw query text (trimmed; case is left as typed — the
     * index normalizes per query). The widget owns the caret.
     */
    public void setQuery(String query) {
        Objects.requireNonNull(query, "query");
        this.query = query.trim();
    }

    /** The trimmed query text; empty when nothing is typed. */
    public String query() {
        return query;
    }

    /**
     * Distinct tag keys across all indexed entries, sorted; computed
     * lazily on first call and cached (the index is immutable).
     */
    public List<String> tags() {
        List<String> cached = cachedTags;
        if (cached == null) {
            final TreeSet<String> set = new TreeSet<>();
            for (PaletteEntry e : index.entries()) {
                set.addAll(e.tags());
            }
            cached = List.copyOf(set);
            cachedTags = cached;
        }
        return cached;
    }

    /**
     * Sets the active tag filter; null or empty clears it. An unknown
     * tag is a programming error ({@link IllegalStateException}) — the
     * widget only offers tags from {@link #tags()}.
     */
    public void setTag(String tagOrNull) {
        if (tagOrNull == null || tagOrNull.isEmpty()) {
            tag = null;
            return;
        }
        if (!tags().contains(tagOrNull)) {
            throw new IllegalStateException("unknown palette tag: " + tagOrNull);
        }
        tag = tagOrNull;
    }

    /** The active tag filter, or null when unset. */
    public String tag() {
        return tag;
    }

    /** Favorite ids in insertion order. */
    public List<String> favorites() {
        return List.copyOf(favorites);
    }

    /** Adds the id (appended) or removes it when already favorite. */
    public void toggleFavorite(String id) {
        Objects.requireNonNull(id, "id");
        final int existing = favorites.indexOf(id);
        if (existing >= 0) {
            favorites.remove(existing);
            return;
        }
        favorites.add(id);
        while (favorites.size() > settings.favoritesCap()) {
            favorites.remove(0);
        }
    }

    public boolean isFavorite(String id) {
        return favorites.contains(id);
    }

    /** Recent ids, newest first. */
    public List<String> recents() {
        return List.copyOf(recents);
    }

    /**
     * Records a use: an existing occurrence is removed first (LRU), the
     * id is prepended, and the list is capped at {@value #RECENTS_CAP}
     * by evicting the oldest.
     */
    public void recordUse(String id) {
        Objects.requireNonNull(id, "id");
        recents.remove(id);
        recents.add(0, id);
        while (recents.size() > settings.recentsCap()) {
            recents.remove(recents.size() - 1);
        }
    }

    /**
     * The grid's row source per the composition rules above: favorites
     * → recents → tag matches for an empty query; search hits (optionally
     * narrowed to the tag filter) for an active query.
     */
    public List<PaletteEntry> results() {
        if (query.isEmpty()) {
            final List<PaletteEntry> out = new ArrayList<>(RESULTS_LIMIT);
            final Set<String> seen = new HashSet<>();
            for (String id : favorites) {
                if (out.size() >= settings.resultsLimit()) {
                    break;
                }
                final PaletteEntry e = entry(id).orElse(null);
                if (e != null && seen.add(id)) {
                    out.add(e);
                }
            }
            for (String id : recents) {
                if (out.size() >= settings.resultsLimit()) {
                    break;
                }
                if (seen.contains(id)) {
                    continue;
                }
                final PaletteEntry e = entry(id).orElse(null);
                if (e != null && seen.add(id)) {
                    out.add(e);
                }
            }
            if (tag != null) {
                for (PaletteEntry e : index.entries()) {
                    if (out.size() >= settings.resultsLimit()) {
                        break;
                    }
                    if (e.tags().contains(tag) && seen.add(e.id())) {
                        out.add(e);
                    }
                }
            }
            return List.copyOf(out);
        }
        final List<PaletteEntry> hits = index.search(query, settings.resultsLimit());
        if (tag == null) {
            return List.copyOf(hits);
        }
        final List<PaletteEntry> out = new ArrayList<>(hits.size());
        for (PaletteEntry e : hits) {
            if (e.tags().contains(tag)) {
                out.add(e);
            }
        }
        return List.copyOf(out);
    }

    /**
     * Linear scan over the indexed entries — favorites/recents may
     * briefly reference ids that are no longer indexed, so callers get
     * an empty {@link Optional} rather than an exception.
     */
    public Optional<PaletteEntry> entry(String id) {
        Objects.requireNonNull(id, "id");
        for (PaletteEntry e : index.entries()) {
            if (e.id().equals(id)) {
                return Optional.of(e);
            }
        }
        return Optional.empty();
    }
}
