package com.aomarai.delta.client.ui.palette;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Panel-facing palette state (§32.7): query trimming, tag filtering and
 * validation, the favorites cap with oldest-eviction, the recents LRU
 * with cap, and the results-view composition rules (dedup order,
 * 200-row cap, search-only during an active query).
 */
class PaletteModelTest {

    private static final String STONE = "minecraft:stone";
    private static final String DIRT = "minecraft:dirt";
    private static final String BRICKS = "minecraft:stone_bricks";
    private static final String GRANITE = "minecraft:granite";

    private static PaletteIndex smallIndex() {
        return PaletteIndex.build(List.of(
                new PaletteEntry(STONE, "Stone", List.of("#a")),
                new PaletteEntry(DIRT, "Dirt", List.of("#a")),
                new PaletteEntry(BRICKS, "Stone Bricks", List.of("#b")),
                new PaletteEntry(GRANITE, "Granite", List.of("#b"))));
    }

    private static List<String> resultIds(List<PaletteEntry> hits) {
        final List<String> out = new ArrayList<>(hits.size());
        for (PaletteEntry hit : hits) {
            out.add(hit.id());
        }
        return out;
    }

    @Test
    void queryIsTrimmedButCasePreserved() {
        final PaletteModel model = new PaletteModel(smallIndex());
        assertEquals("", model.query());
        model.setQuery("  STONE ");
        assertEquals("STONE", model.query());
    }

    @Test
    void tagsAreDistinctSortedAndImmutable() {
        final PaletteModel model = new PaletteModel(smallIndex());
        assertEquals(List.of("#a", "#b"), model.tags());
        assertThrows(UnsupportedOperationException.class, () -> model.tags().add("#x"));
    }

    @Test
    void tagSetClearsAndRejectsUnknown() {
        final PaletteModel model = new PaletteModel(smallIndex());
        assertNull(model.tag());
        model.setTag("#a");
        assertEquals("#a", model.tag());
        model.setTag("");
        assertNull(model.tag());
        model.setTag("#b");
        model.setTag(null);
        assertNull(model.tag());
        assertThrows(IllegalStateException.class, () -> model.setTag("#nope"));
    }

    @Test
    void favoritesToggleAppendsAndRemoves() {
        final PaletteModel model = new PaletteModel(smallIndex());
        model.toggleFavorite(STONE);
        model.toggleFavorite(DIRT);
        assertEquals(List.of(STONE, DIRT), model.favorites());
        assertTrue(model.isFavorite(STONE));
        model.toggleFavorite(STONE);
        assertFalse(model.isFavorite(STONE));
        assertEquals(List.of(DIRT), model.favorites());
    }

    @Test
    void favoritesCapEvictsOldest() {
        final PaletteModel model = new PaletteModel(smallIndex());
        for (int i = 0; i < 70; i++) {
            model.toggleFavorite("blk_" + i);
        }
        final List<String> favorites = model.favorites();
        assertEquals(PaletteModel.FAVORITES_CAP, favorites.size());
        assertEquals("blk_6", favorites.get(0));
        assertEquals("blk_69", favorites.get(63));
    }

    @Test
    void recentsAreNewestFirstLru() {
        final PaletteModel model = new PaletteModel(smallIndex());
        model.recordUse(STONE);
        model.recordUse(DIRT);
        model.recordUse(BRICKS);
        assertEquals(List.of(BRICKS, DIRT, STONE), model.recents());
        model.recordUse(STONE);
        assertEquals(List.of(STONE, BRICKS, DIRT), model.recents());
    }

    @Test
    void recentsCapEvictsOldest() {
        final PaletteModel model = new PaletteModel(smallIndex());
        for (int i = 0; i < 30; i++) {
            model.recordUse("blk_" + i);
        }
        final List<String> recents = model.recents();
        assertEquals(PaletteModel.RECENTS_CAP, recents.size());
        assertEquals("blk_29", recents.get(0));
        assertEquals("blk_6", recents.get(23));
    }

    @Test
    void emptyQueryComposesFavoritesRecentsThenTaggedEntries() {
        final PaletteModel model = new PaletteModel(smallIndex());
        model.toggleFavorite(BRICKS);
        model.recordUse(BRICKS);
        model.recordUse(DIRT);
        model.recordUse(STONE);
        // Favorites, then recents newest-first deduped against favorites.
        assertEquals(List.of(BRICKS, STONE, DIRT), resultIds(model.results()));
        // Tag section appends index-order tag members, deduped.
        model.setTag("#b");
        assertEquals(List.of(BRICKS, STONE, DIRT, GRANITE), resultIds(model.results()));
    }

    @Test
    void emptyQueryWithoutAnyStateIsEmpty() {
        final PaletteModel model = new PaletteModel(smallIndex());
        assertTrue(model.results().isEmpty());
    }

    @Test
    void emptyQueryResultsAreCappedAtLimit() {
        final List<PaletteEntry> corpus = new ArrayList<>(300);
        for (int i = 0; i < 300; i++) {
            corpus.add(new PaletteEntry("blk_" + i, "Block " + i, List.of("#x")));
        }
        final PaletteModel model = new PaletteModel(PaletteIndex.build(corpus));
        for (int i = 0; i < 150; i++) {
            model.toggleFavorite("blk_" + i);
        }
        for (int i = 177; i <= 200; i++) {
            model.recordUse("blk_" + i);
        }
        model.setTag("#x");
        final List<String> ids = resultIds(model.results());
        assertEquals(PaletteModel.RESULTS_LIMIT, ids.size());
        // Composition: favorites (capped at 64 — the oldest 86 evicted),
        // then recents (newest first), then tag matches in index order,
        // all deduped and cut at the 200-row cap.
        assertEquals("blk_86", ids.get(0));
        assertEquals("blk_149", ids.get(63));
        assertEquals("blk_200", ids.get(64));
        assertEquals("blk_177", ids.get(87));
        assertEquals("blk_0", ids.get(88));
        assertEquals("blk_85", ids.get(173));
        assertEquals("blk_150", ids.get(174));
        assertEquals("blk_175", ids.get(199));
    }

    @Test
    void activeQueryShowsSearchHitsOnlyWithTagAndFilter() {
        final PaletteModel model = new PaletteModel(smallIndex());
        model.toggleFavorite(DIRT);
        model.setQuery("stone");
        // Search hits only — the favorite ("Dirt") is NOT prepended.
        assertEquals(List.of(STONE, BRICKS), resultIds(model.results()));
        // Tag filter narrows hits (AND semantics).
        model.setTag("#b");
        assertEquals(List.of(BRICKS), resultIds(model.results()));
        model.setTag(null);
        assertEquals(List.of(STONE, BRICKS), resultIds(model.results()));
    }

    @Test
    void entryLookup() {
        final PaletteModel model = new PaletteModel(smallIndex());
        final Optional<PaletteEntry> found = model.entry(STONE);
        assertTrue(found.isPresent());
        assertEquals("Stone", found.get().name());
        assertTrue(model.entry("minecraft:nonexistent").isEmpty());
    }

    @Test
    void resultsListsAreImmutable() {
        final PaletteModel model = new PaletteModel(smallIndex());
        model.toggleFavorite(STONE);
        final List<PaletteEntry> results = model.results();
        assertThrows(UnsupportedOperationException.class, () -> results.add(null));
        assertThrows(UnsupportedOperationException.class, () -> model.favorites().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> model.recents().add("x"));
    }
}
