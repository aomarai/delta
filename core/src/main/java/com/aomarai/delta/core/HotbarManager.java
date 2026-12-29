package com.aomarai.delta.core;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * Hotbar manager (M15, #287): nine slots, each holding a tool id.
 * Pure model; the client binds it to the vanilla hotbar.
 */
@NullMarked
public final class HotbarManager {

    public static final int SLOTS = 9;

    private final String[] slots = new String[SLOTS];

    /** Place a tool in a slot. */
    public void set(int slot, String toolId) {
        slots[check(slot)] = toolId;
    }

    public String get(int slot) {
        return slots[check(slot)];
    }

    /** Swap two slots. */
    public void swap(int a, int b) {
        String tmp = slots[check(a)];
        slots[a] = slots[check(b)];
        slots[b] = tmp;
    }

    /** Snapshot of non-empty slots in order. */
    public List<String> filled() {
        List<String> out = new ArrayList<>();
        for (String slot : slots) {
            if (slot != null) {
                out.add(slot);
            }
        }
        return List.copyOf(out);
    }

    private static int check(int slot) {
        if (slot < 0 || slot >= SLOTS) {
            throw new IllegalArgumentException("hotbar slot out of range: " + slot);
        }
        return slot;
    }
}
