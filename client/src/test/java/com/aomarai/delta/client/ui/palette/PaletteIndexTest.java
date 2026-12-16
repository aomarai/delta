package com.aomarai.delta.client.ui.palette;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Scoring tiers, deterministic tiebreak, limit clamping, empty-query
 * behavior, namespace-stripped tokens, and the §33.13 latency regime:
 * 50,000 synthetic entries, 1,000 seeded queries, total budget 500 ms,
 * worst single query 20 ms.
 */
class PaletteIndexTest {

    private static PaletteEntry e(String id, String name, String... tags) {
        return new PaletteEntry(id, name, List.of(tags));
    }

    private static List<String> ids(List<PaletteEntry> hits) {
        final List<String> out = new ArrayList<>(hits.size());
        for (PaletteEntry hit : hits) {
            out.add(hit.id());
        }
        return out;
    }

    @Test
    void nameExactBeatsNamePrefix() {
        final PaletteIndex index = PaletteIndex.build(List.of(
                e("minecraft:stone_bricks", "Stone Bricks"),
                e("minecraft:stone", "Stone")));
        // Query "stone": exact name (100) ranks above prefix (80);
        // normalization is case-insensitive and trims.
        assertEquals(List.of("minecraft:stone", "minecraft:stone_bricks"),
                ids(index.search("  STONE  ", 10)));
    }

    @Test
    void idExactBeatsIdPrefix() {
        final PaletteIndex index = PaletteIndex.build(List.of(
                e("minecraft:furnace_lit", "Furnace Lit"),
                e("minecraft:furnace", "Furnace")));
        assertEquals(List.of("minecraft:furnace", "minecraft:furnace_lit"),
                ids(index.search("minecraft:furnace", 10)));
    }

    @Test
    void namePrefixBeatsIdPrefix() {
        final PaletteIndex index = PaletteIndex.build(List.of(
                e("stone_rod", "Rod"),
                e("minecraft:rock", "Stone")));
        // "sto": name prefix (80) above id prefix (70).
        assertEquals(List.of("minecraft:rock", "stone_rod"),
                ids(index.search("sto", 10)));
    }

    @Test
    void namespaceStrippedTokenUpgradesOverPlainIdContains() {
        final PaletteIndex index = PaletteIndex.build(List.of(
                e("minecraft:deepslate_stone_ore", "Basalt"),
                e("mod:stone", "Rock")));
        // "stone" is a substring of both ids (tier 40), but only "mod:stone"
        // has a namespace-stripped token starting with it (tier 60) — the
        // stripped token must lift it above the plain contains match.
        assertEquals(List.of("mod:stone", "minecraft:deepslate_stone_ore"),
                ids(index.search("stone", 10)));
    }

    @Test
    void fullIdTokenStillSearchableWithNamespace() {
        final PaletteIndex index = PaletteIndex.build(List.of(e("mod:stone", "Rock")));
        assertEquals(List.of("mod:stone"), ids(index.search("mod:stone", 10)));
    }

    @Test
    void nameContainsScores() {
        final PaletteIndex index = PaletteIndex.build(List.of(e("minecraft:basalt", "Basalt")));
        assertEquals(List.of("minecraft:basalt"), ids(index.search("alt", 10)));
    }

    @Test
    void allQueryTokensMatchInAnyOrder() {
        final PaletteIndex index = PaletteIndex.build(List.of(
                e("minecraft:granite", "Granite"),
                e("minecraft:red_stone_road", "Red Stone Road")));
        // "road stone": no string tier fires, but every query token
        // prefix-matches some token (tier 30) — order-independent.
        assertEquals(List.of("minecraft:red_stone_road"),
                ids(index.search("road stone", 10)));
    }

    @Test
    void nonMatchIsExcluded() {
        final PaletteIndex index = PaletteIndex.build(List.of(e("minecraft:stone", "Stone")));
        assertTrue(index.search("zzzqx", 10).isEmpty());
    }

    @Test
    void tieBreaksLexicographicallyByIdRegardlessOfBuildOrder() {
        final List<PaletteEntry> a = List.of(
                e("minecraft:zzz_c", "C"),
                e("minecraft:zzz_a", "A"),
                e("minecraft:zzz_b", "B"));
        final List<PaletteEntry> b = List.of(
                e("minecraft:zzz_b", "B"),
                e("minecraft:zzz_c", "C"),
                e("minecraft:zzz_a", "A"));
        // All tier 40 (id contains); identical tier and id across builds
        // => identical, id-ascending order.
        assertEquals(List.of("minecraft:zzz_a", "minecraft:zzz_b", "minecraft:zzz_c"),
                ids(PaletteIndex.build(a).search("zzz", 10)));
        assertEquals(List.of("minecraft:zzz_a", "minecraft:zzz_b", "minecraft:zzz_c"),
                ids(PaletteIndex.build(b).search("zzz", 10)));
    }

    @Test
    void limitClampsAndNonPositiveLimitIsEmpty() {
        final PaletteIndex index = PaletteIndex.build(List.of(
                e("minecraft:zzz_a", "A"),
                e("minecraft:zzz_b", "B"),
                e("minecraft:zzz_c", "C"),
                e("minecraft:zzz_d", "D"),
                e("minecraft:zzz_e", "E")));
        assertEquals(5, index.search("zzz", 100).size());
        assertEquals(List.of("minecraft:zzz_a", "minecraft:zzz_b"),
                ids(index.search("zzz", 2)));
        assertTrue(index.search("zzz", 0).isEmpty());
        assertTrue(index.search("zzz", -1).isEmpty());
    }

    @Test
    void emptyOrWhitespaceQueryReturnsEmpty() {
        final PaletteIndex index = PaletteIndex.build(List.of(e("minecraft:stone", "Stone")));
        assertTrue(index.search("", 10).isEmpty());
        assertTrue(index.search("   ", 10).isEmpty());
    }

    @Test
    void sizeAndEntriesView() {
        final List<PaletteEntry> corpus = List.of(
                e("minecraft:stone", "Stone"),
                e("minecraft:dirt", "Dirt"));
        final PaletteIndex index = PaletteIndex.build(corpus);
        assertEquals(2, index.size());
        assertEquals(corpus, index.entries());
        assertThrows(UnsupportedOperationException.class,
                () -> index.entries().add(e("x", "X")));
    }

    @Test
    void nullQueryRejected() {
        final PaletteIndex index = PaletteIndex.build(List.of());
        assertThrows(NullPointerException.class, () -> index.search(null, 10));
    }

    // ---- §33.13 latency regime: 50k entries, 1000 seeded queries. ----

    private static final String[] WORDS = {
        "stone", "granite", "deepslate", "cobblestone", "diorite", "andesite",
        "grass", "dirt", "oak", "spruce", "birch", "jungle", "acacia", "dark",
        "iron", "gold", "diamond", "emerald", "copper", "brick", "wood",
        "glass", "torch", "lever", "rail", "stairs", "slab", "wall", "fence",
        "door", "trapdoor", "button", "pressure", "plate", "redstone",
        "comparator", "repeater", "observer", "piston", "sticky", "hopper",
        "dropper", "dispenser", "enchanting", "table", "brewing", "stand",
        "cauldron", "furnace", "blast", "smoker", "campfire", "beacon",
        "conduit", "lantern", "chain", "amber", "crystal", "shard", "ore"
    };

    private static String sampleQuery(Random rng) {
        switch (rng.nextInt(6)) {
            case 0:
                return WORDS[rng.nextInt(WORDS.length)];
            case 1:
                return WORDS[rng.nextInt(WORDS.length)] + " " + WORDS[rng.nextInt(WORDS.length)];
            case 2:
                return "delta:" + WORDS[rng.nextInt(WORDS.length)];
            case 3:
                return Integer.toString(rng.nextInt(50_000));
            case 4:
                return WORDS[rng.nextInt(WORDS.length)].substring(0, 2);
            default:
                return "zzzqx" + rng.nextInt(1000);
        }
    }

    @Test
    void latencyBudgetOverFiftyThousandEntries() {
        final List<PaletteEntry> corpus = new ArrayList<>(50_000);
        for (int i = 0; i < 50_000; i++) {
            final String a = WORDS[i % WORDS.length];
            final String b = WORDS[(i / WORDS.length) % WORDS.length];
            corpus.add(new PaletteEntry(
                    "delta:" + a + "_" + b + "_" + i, a + " " + b + " " + i, List.of()));
        }
        final PaletteIndex index = PaletteIndex.build(corpus);
        assertEquals(50_000, index.size());

        final Random rng = new Random(20261216L);
        // Warmup so the measured window runs on compiled code.
        for (int w = 0; w < 50; w++) {
            index.search(sampleQuery(rng), 200);
        }
        long totalNanos = 0;
        long worstNanos = 0;
        for (int q = 0; q < 1000; q++) {
            final String query = sampleQuery(rng);
            final long t0 = System.nanoTime();
            // A throw from search() fails this test (contract: never throws).
            final List<PaletteEntry> hits = index.search(query, 200);
            final long elapsed = System.nanoTime() - t0;
            assertTrue(hits.size() <= 200, "limit exceeded for query: " + query);
            totalNanos += elapsed;
            worstNanos = Math.max(worstNanos, elapsed);
        }
        final long totalMs = totalNanos / 1_000_000;
        final long worstMs = worstNanos / 1_000_000;
        assertTrue(totalMs < 500, "1000 searches took " + totalMs + " ms (budget 500 ms)");
        assertTrue(worstMs < 20, "worst single search took " + worstMs + " ms (budget 20 ms)");
    }
}
