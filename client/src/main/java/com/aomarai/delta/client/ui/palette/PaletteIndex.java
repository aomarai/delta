package com.aomarai.delta.client.ui.palette;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Prebuilt search index over a fixed block-palette corpus — the
 * §33.13/§33.14 palette performance regime: per-keystroke search latency
 * at tens of thousands of entries with a prebuilt token index and a
 * single linear scoring pass per query. (Grid virtualization from
 * §33.14 is a widget concern and deliberately not modeled here.)
 *
 * <p>What {@link #build(List)} precomputes per entry, in parallel
 * arrays stored in id-ascending scan order: the lowercased name and id,
 * the token array (name and id split on non-token characters, plus
 * namespace-stripped variants — "minecraft:stone" yields both
 * "minecraft:stone" and "stone"), a character-occupancy bitmask and a
 * token-initial-character bitmask. The masks give the inner loop an
 * O(1) reject: an entry whose characters cannot cover the query cannot
 * match any tier, so all string work is skipped for it.
 *
 * <p>{@link #search(String, int)} is O(n) per query by contract.
 * Scoring tiers (higher wins): 100 exact name, 90 exact id, 80 name
 * prefix, 70 id prefix, 60 any single token starts with the query, 50
 * name contains, 40 id contains, 30 every whitespace-split query token
 * prefix-matches some entry token (any order). The scan already runs in
 * id-ascending order and matches are stable-count-sorted by tier, so
 * ties break lexicographically by id and the result is fully
 * deterministic.
 *
 * <p>Allocation: one result list plus two n-sized scratch arrays per
 * call. That is the documented P0 choice (§33.14 "measure, do not
 * guess") — predictable O(n) total work beats a bounded insertion
 * buffer's O(n·limit) worst case; a pooled scratch buffer can replace
 * the arrays if profiling ever demands it.
 *
 * <p>Immutable once built; safe for concurrent search.
 */
public final class PaletteIndex {

    /** Scoring tiers; the rank of a score is {@code (100 - score) / 10}. */
    private static final int TIER_NAME_EXACT = 100;
    private static final int TIER_ID_EXACT = 90;
    private static final int TIER_NAME_PREFIX = 80;
    private static final int TIER_ID_PREFIX = 70;
    private static final int TIER_TOKEN_PREFIX = 60;
    private static final int TIER_NAME_CONTAINS = 50;
    private static final int TIER_ID_CONTAINS = 40;
    private static final int TIER_ALL_TOKENS = 30;
    private static final int TIER_COUNT = 8;

    /** Corpus in build order — backs {@link #entries()} only. */
    private final PaletteEntry[] entries;
    private final List<PaletteEntry> entriesView;

    // Hot search state, all in id-ascending scan order (index k).
    private final PaletteEntry[] scanEntries;
    private final String[] lowerNames;
    private final String[] lowerIds;
    private final String[][] tokens;
    private final long[] charMasks;
    private final long[] tokenStartMasks;
    /**
     * Per-entry bitmask of hashed token two-char prefixes (64 slots).
     * Collisions only ever cause a false pass (the token scan then
     * verifies), never a false reject.
     */
    private final long[] tokenPrefix2Masks;
    private final int[] nameLens;
    private final int[] idLens;
    private final int size;

    private PaletteIndex(PaletteEntry[] entries, PaletteEntry[] scanEntries, String[] lowerNames,
            String[] lowerIds, String[][] tokens, long[] charMasks, long[] tokenStartMasks,
            long[] tokenPrefix2Masks, int[] nameLens, int[] idLens) {
        this.entries = entries;
        this.entriesView = Collections.unmodifiableList(Arrays.asList(entries));
        this.scanEntries = scanEntries;
        this.lowerNames = lowerNames;
        this.lowerIds = lowerIds;
        this.tokens = tokens;
        this.charMasks = charMasks;
        this.tokenStartMasks = tokenStartMasks;
        this.tokenPrefix2Masks = tokenPrefix2Masks;
        this.nameLens = nameLens;
        this.idLens = idLens;
        this.size = entries.length;
    }

    /**
     * Builds the index over {@code entries}, preserving their order for
     * {@link #entries()} and for the empty-query composition order the
     * model uses. Duplicate ids are allowed; search tiebreaks then fall
     * back to build order within equal ids (stable sorts throughout).
     */
    public static PaletteIndex build(List<PaletteEntry> entries) {
        Objects.requireNonNull(entries, "entries");
        final int n = entries.size();
        final PaletteEntry[] entriesArr = new PaletteEntry[n];
        final String[] lowerNames = new String[n];
        final String[] lowerIds = new String[n];
        final String[][] tokens = new String[n][];
        final long[] charMasks = new long[n];
        final long[] tokenStartMasks = new long[n];
        final long[] prefix2Masks = new long[n];
        final int[] nameLens = new int[n];
        final int[] idLens = new int[n];
        for (int i = 0; i < n; i++) {
            final PaletteEntry e = entries.get(i);
            entriesArr[i] = e;
            final String ln = e.name().toLowerCase(Locale.ROOT);
            final String li = e.id().toLowerCase(Locale.ROOT);
            lowerNames[i] = ln;
            lowerIds[i] = li;
            nameLens[i] = ln.length();
            idLens[i] = li.length();
            final List<String> toks = new ArrayList<>();
            appendSplit(toks, ln);
            appendNamespaceStripped(toks, ln);
            appendSplit(toks, li);
            appendNamespaceStripped(toks, li);
            tokens[i] = toks.toArray(String[]::new);
            charMasks[i] = maskOf(ln) | maskOf(li);
            tokenStartMasks[i] = startMaskOf(tokens[i]);
            prefix2Masks[i] = prefix2MaskOf(tokens[i]);
        }
        // Sort entry indices by lowercased id ascending; the search
        // arrays are then stored in that order so the hot loop walks
        // memory sequentially with no indirection.
        final Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
        }
        Arrays.sort(order, (a, b) -> lowerIds[a].compareTo(lowerIds[b]));
        final PaletteEntry[] scanEntries = new PaletteEntry[n];
        final String[] scanNames = new String[n];
        final String[] scanIds = new String[n];
        final String[][] scanTokens = new String[n][];
        final long[] scanCharMasks = new long[n];
        final long[] scanStartMasks = new long[n];
        final long[] scanPrefix2Masks = new long[n];
        final int[] scanNameLens = new int[n];
        final int[] scanIdLens = new int[n];
        for (int k = 0; k < n; k++) {
            final int i = order[k];
            scanEntries[k] = entriesArr[i];
            scanNames[k] = lowerNames[i];
            scanIds[k] = lowerIds[i];
            scanTokens[k] = tokens[i];
            scanCharMasks[k] = charMasks[i];
            scanStartMasks[k] = tokenStartMasks[i];
            scanPrefix2Masks[k] = prefix2Masks[i];
            scanNameLens[k] = nameLens[i];
            scanIdLens[k] = idLens[i];
        }
        return new PaletteIndex(entriesArr, scanEntries, scanNames, scanIds, scanTokens,
                scanCharMasks, scanStartMasks, scanPrefix2Masks, scanNameLens, scanIdLens);
    }

    /**
     * Scores every entry against {@code query} and returns the best
     * {@code limit} results, tier order first, id-ascending within a
     * tier (§33.13 deterministic per-keystroke search).
     *
     * <p>Normalization: trim + lowercase (root locale). An empty query
     * returns an empty list — the caller composes favorites/recents
     * itself (§32.7). A non-positive {@code limit} returns an empty
     * list; a larger limit is clamped to the match count. Fast excludes:
     * per-entry length gates skip string comparisons when the query is
     * longer than that entry's name or id, and the character masks
     * reject entries that cannot contain the query's characters at all.
     *
     * <p>The returned list is freshly allocated per call and safe to
     * mutate; index state is never touched.
     */
    public List<PaletteEntry> search(String query, int limit) {
        Objects.requireNonNull(query, "query");
        if (limit <= 0 || size == 0) {
            return List.of();
        }
        final String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return List.of();
        }
        final String[] qTokens = q.split("\\s+");
        final int qLen = q.length();
        long qMask = 0;
        for (int i = 0; i < qLen; i++) {
            final int bit = charBit(q.charAt(i));
            if (bit >= 0) {
                qMask |= 1L << bit;
            }
        }
        final int n = size;
        final int[] matchIdx = new int[n];
        final byte[] matchRank = new byte[n];
        int matches = 0;
        for (int k = 0; k < n; k++) {
            if ((qMask & ~charMasks[k]) != 0) {
                continue;
            }
            final int score = scoreEntry(k, q, qTokens, qLen);
            if (score > 0) {
                matchIdx[matches] = k;
                matchRank[matches] = (byte) ((TIER_NAME_EXACT - score) / 10);
                matches++;
            }
        }
        if (matches == 0) {
            return List.of();
        }
        // Stable counting sort by tier rank: the scan is already
        // id-ascending, so the scatter yields (tier desc, id asc).
        final int cap = Math.min(limit, matches);
        final int[] rankCount = new int[TIER_COUNT];
        for (int j = 0; j < matches; j++) {
            rankCount[matchRank[j]]++;
        }
        final int[] pos = new int[TIER_COUNT];
        int acc = 0;
        for (int r = 0; r < TIER_COUNT; r++) {
            pos[r] = acc;
            acc += rankCount[r];
        }
        final int[] outIdx = new int[cap];
        int filled = 0;
        for (int j = 0; j < matches; j++) {
            final int r = matchRank[j];
            if (pos[r] < cap) {
                outIdx[pos[r]] = matchIdx[j];
                filled++;
            }
            pos[r]++;
        }
        final ArrayList<PaletteEntry> result = new ArrayList<>(filled);
        for (int k = 0; k < filled; k++) {
            result.add(scanEntries[outIdx[k]]);
        }
        return result;
    }

    /** Number of indexed entries. */
    public int size() {
        return size;
    }

    /** Unmodifiable view of the corpus in build order (§32.7 palette order). */
    public List<PaletteEntry> entries() {
        return entriesView;
    }

    private int scoreEntry(int k, String q, String[] qTokens, int qLen) {
        final String lName = lowerNames[k];
        final String lId = lowerIds[k];
        int score = 0;
        if (qLen <= nameLens[k]) {
            if (lName.equals(q)) {
                return TIER_NAME_EXACT;
            }
            if (lName.startsWith(q)) {
                score = TIER_NAME_PREFIX;
            } else if (lName.contains(q)) {
                score = TIER_NAME_CONTAINS;
            }
        }
        if (qLen <= idLens[k]) {
            if (lId.equals(q)) {
                return TIER_ID_EXACT;
            }
            if (lId.startsWith(q)) {
                score = Math.max(score, TIER_ID_PREFIX);
            } else if (score < TIER_ID_CONTAINS && lId.contains(q)) {
                // contains (40) can only raise the max when nothing
                // higher already scored; skip the scan otherwise.
                score = TIER_ID_CONTAINS;
            }
        }
        // Token-tier shortcut: a token is a substring of the name or id,
        // so a single-token query whose string tiers scored 0 can never
        // token-match — the scan is skipped for those entries entirely.
        if (qTokens.length == 1) {
            if (score == TIER_NAME_CONTAINS || score == TIER_ID_CONTAINS) {
                score = Math.max(score, tokenPrefixTier(k, q));
            }
        } else if (score < TIER_TOKEN_PREFIX) {
            score = Math.max(score, allTokensTier(k, qTokens));
        }
        return score;
    }

    /**
     * Tier 60: any single token starts with the (whitespace-free) query.
     * One- and two-char gates reject in O(1) before any token scan.
     */
    private int tokenPrefixTier(int k, String q) {
        if (!tokenCouldStartWith(k, q)) {
            return 0;
        }
        for (String t : tokens[k]) {
            if (t.startsWith(q)) {
                return TIER_TOKEN_PREFIX;
            }
        }
        return 0;
    }

    /**
     * Tier 30: every whitespace-split query token prefix-matches some
     * entry token (any order). Unlike tier 60 this can fire with a score
     * of 0 — the full query string need not be a substring of anything.
     */
    private int allTokensTier(int k, String[] qTokens) {
        final String[] toks = tokens[k];
        for (String qt : qTokens) {
            if (!tokenCouldStartWith(k, qt)) {
                return 0;
            }
            boolean found = false;
            for (String t : toks) {
                if (t.startsWith(qt)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return 0;
            }
        }
        return TIER_ALL_TOKENS;
    }

    /**
     * O(1) necessary-condition gate for "some token starts with
     * {@code qt}": the token-initial mask rejects unmatched first
     * chars, and for {@code qt} of two or more chars the hashed
     * two-char-prefix mask rejects unmatched pairs. Both only ever
     * pass or reject soundly — a gate "no" proves no token can match,
     * a gate "yes" may still fail the token scan.
     */
    private boolean tokenCouldStartWith(int k, String qt) {
        final char c0 = qt.charAt(0);
        final int bit = charBit(c0);
        if (bit < 0 || (tokenStartMasks[k] & (1L << bit)) == 0) {
            return false;
        }
        if (qt.length() >= 2) {
            final int slot = pairSlot(qt.charAt(0), qt.charAt(1));
            if ((tokenPrefix2Masks[k] & (1L << slot)) == 0) {
                return false;
            }
        }
        return true;
    }

    /** Splits {@code s} on non-token characters into {@code out}, dropping empties. */
    private static void appendSplit(List<String> out, String s) {
        int start = -1;
        for (int i = 0; i <= s.length(); i++) {
            final boolean cont = i < s.length() && isTokenChar(s.charAt(i));
            if (cont) {
                if (start < 0) {
                    start = i;
                }
            } else if (start >= 0) {
                out.add(s.substring(start, i));
                start = -1;
            }
        }
    }

    /**
     * Adds the namespace-stripped remainder of {@code s} (the part after
     * the first ':') so "minecraft:stone" is searchable as both
     * "minecraft:stone" and "stone" (§33.13 token index).
     */
    private static void appendNamespaceStripped(List<String> out, String s) {
        final int colon = s.indexOf(':');
        if (colon >= 0 && colon + 1 < s.length()) {
            appendSplit(out, s.substring(colon + 1));
        }
    }

    private static boolean isTokenChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == ':' || c == '['
                || c == ']' || c == '=' || c == ',' || c == '.';
    }

    /**
     * Bit position of a character in the occupancy masks: a-z, 0-9, then
     * {@code _ : [ ] = , .}; anything else (whitespace, punctuation)
     * maps to -1 and is ignored by both sides of the mask test.
     */
    private static int charBit(char c) {
        if (c >= 'a' && c <= 'z') {
            return c - 'a';
        }
        if (c >= '0' && c <= '9') {
            return 26 + (c - '0');
        }
        switch (c) {
            case '_': return 36;
            case ':': return 37;
            case '[': return 38;
            case ']': return 39;
            case '=': return 40;
            case ',': return 41;
            case '.': return 42;
            default: return -1;
        }
    }

    private static long maskOf(String s) {
        long mask = 0;
        for (int i = 0; i < s.length(); i++) {
            final int bit = charBit(s.charAt(i));
            if (bit >= 0) {
                mask |= 1L << bit;
            }
        }
        return mask;
    }

    private static long startMaskOf(String[] toks) {
        long mask = 0;
        for (String t : toks) {
            final int bit = charBit(t.charAt(0));
            if (bit >= 0) {
                mask |= 1L << bit;
            }
        }
        return mask;
    }

    /** Hash slot of a token two-char prefix; collisions only cause false passes. */
    private static int pairSlot(char c1, char c2) {
        return (c1 * 31 + c2) & 63;
    }

    private static long prefix2MaskOf(String[] toks) {
        long mask = 0;
        for (String t : toks) {
            if (t.length() >= 2) {
                mask |= 1L << pairSlot(t.charAt(0), t.charAt(1));
            }
        }
        return mask;
    }
}
