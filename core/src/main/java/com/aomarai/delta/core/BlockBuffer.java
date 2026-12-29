package com.aomarai.delta.core;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * A forwards/backwards edit buffer over 16³ sections: a map from packed
 * section key to the new state-id array for that section, plus the
 * captured old state (backwards) and compressed block entities. This is
 * the pure model behind the apply path (#279): the adapter layer turns a
 * {@link BlockBuffer} into {@code PalettedContainer}s at apply time, and
 * the dispatcher sends one section per chunk of the wire packet.
 *
 * <p>Section keys pack chunk coordinates the way {@code BlockPos.asLong}
 * packs positions (26 bits X, 12 bits Y, 26 bits Z), shifted by 4 bits
 * for chunk coordinates. No-op writes (old == new) are dropped by
 * {@link #optimize()} so inverse patches stay small (hard rule: exclude
 * no-op writes from inverse capture).
 */
@NullMarked
public final class BlockBuffer {

    /** Section volume: 16×16×16. */
    public static final int SECTION_VOLUME = 4096;

    private final HashMap<Long, int[]> sections = new HashMap<>();
    private final HashMap<Long, int[]> backwards = new HashMap<>();
    private final HashMap<Long, Map<Short, CompressedBlockEntity>> blockEntities = new HashMap<>();

    /** Pack chunk coordinates into a section key. */
    public static long sectionKey(int chunkX, int chunkY, int chunkZ) {
        return ((long) (chunkX & 0x3FFFFFF) << 38)
                | ((long) (chunkZ & 0x3FFFFFF) << 12)
                | ((long) (chunkY & 0xFFF));
    }

    public static int sectionKeyX(long key) {
        long v = (key >> 38) & 0x3FFFFFFL;
        return v >= (1L << 25) ? (int) (v - (1L << 26)) : (int) v;
    }

    public static int sectionKeyY(long key) {
        long v = key & 0xFFFL;
        return v >= (1L << 11) ? (int) (v - (1L << 12)) : (int) v;
    }

    public static int sectionKeyZ(long key) {
        long v = (key >> 12) & 0x3FFFFFFL;
        return v >= (1L << 25) ? (int) (v - (1L << 26)) : (int) v;
    }

    /** Set one block in a section, allocating the section on first write. */
    public void setBlock(int x, int y, int z, int stateId) {
        long key = sectionKey(x >> 4, y >> 4, z >> 4);
        int[] section = sections.computeIfAbsent(key, k -> new int[SECTION_VOLUME]);
        section[localIndex(x, y, z)] = stateId;
    }

    /** Set a whole section (copied defensively). */
    public void putSection(long key, int[] stateIds) {
        if (stateIds.length != SECTION_VOLUME) {
            throw new IllegalArgumentException("section must hold " + SECTION_VOLUME + " ids");
        }
        sections.put(key, Arrays.copyOf(stateIds, stateIds.length));
    }

    /** Record the pre-edit state for a section (backwards buffer). */
    public void putBackwards(long key, int[] oldStateIds) {
        if (oldStateIds.length != SECTION_VOLUME) {
            throw new IllegalArgumentException("section must hold " + SECTION_VOLUME + " ids");
        }
        backwards.put(key, Arrays.copyOf(oldStateIds, oldStateIds.length));
    }

    /** Attach a compressed block entity at a world position. */
    public void putBlockEntity(int x, int y, int z, CompressedBlockEntity entity) {
        long key = sectionKey(x >> 4, y >> 4, z >> 4);
        short offset = (short) ((x & 0xF) | ((y & 0xF) << 4) | ((z & 0xF) << 8));
        blockEntities.computeIfAbsent(key, k -> new HashMap<>()).put(offset, entity);
    }

    /** Block entity at a world position, or {@code null} when absent. */
    @Nullable
    public CompressedBlockEntity getBlockEntity(int x, int y, int z) {
        long key = sectionKey(x >> 4, y >> 4, z >> 4);
        Map<Short, CompressedBlockEntity> chunk = blockEntities.get(key);
        if (chunk == null) {
            return null;
        }
        short offset = (short) ((x & 0xF) | ((y & 0xF) << 4) | ((z & 0xF) << 8));
        return chunk.get(offset);
    }

    /** Number of touched sections. */
    public int sectionCount() {
        return sections.size();
    }

    /** Sorted section keys (deterministic send order). */
    public long[] sectionKeys() {
        long[] keys = new long[sections.size()];
        int i = 0;
        for (Long key : sections.keySet()) {
            keys[i++] = key;
        }
        Arrays.sort(keys);
        return keys;
    }

    /** Forward state array for a section (defensive copy), or {@code null}. */
    public int @Nullable [] getSection(long key) {
        int[] section = sections.get(key);
        return section == null ? null : Arrays.copyOf(section, section.length);
    }

    /** Backwards (pre-edit) state array for a section (defensive copy), or {@code null}. */
    public int @Nullable [] getBackwards(long key) {
        int[] section = backwards.get(key);
        return section == null ? null : Arrays.copyOf(section, section.length);
    }

    /** Drop sections whose forward state is identical to the backwards state. */
    public void optimize() {
        var it = sections.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, int[]> entry = it.next();
            int[] old = backwards.get(entry.getKey());
            if (old != null && Arrays.equals(old, entry.getValue())) {
                it.remove();
            }
        }
    }

    /** True when the forward buffer is empty after {@link #optimize()}. */
    public boolean isEmpty() {
        return sections.isEmpty();
    }

    /** Estimated RAM cost: 4 bytes per state id plus block-entity payloads. */
    public long estimateSizeInRAM() {
        long total = 0;
        for (int[] section : sections.values()) {
            total += (long) section.length * 4L;
        }
        for (Map<Short, CompressedBlockEntity> chunk : blockEntities.values()) {
            for (CompressedBlockEntity entity : chunk.values()) {
                total += entity.compressed().length + 8L;
            }
        }
        return total;
    }

    private static int localIndex(int x, int y, int z) {
        return ((x & 0xF) << 8) | ((y & 0xF) << 4) | (z & 0xF);
    }
}
