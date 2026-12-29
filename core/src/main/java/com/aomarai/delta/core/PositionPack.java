package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * The canonical block-position packing (M10, #224): vanilla
 * BlockPos.asLong layout — 26 bits X, 12 bits Y, 26 bits Z — with
 * sign extension on unpack. One implementation for every core
 * position set, distance field, and history origin.
 */
@NullMarked
public final class PositionPack {

    private PositionPack() {}

    public static long pack(long x, long y, long z) {
        return ((x & 0x3FFFFFFL) << 38) | ((z & 0x3FFFFFFL) << 12) | (y & 0xFFFL);
    }

    public static long x(long packed) {
        long v = (packed >> 38) & 0x3FFFFFFL;
        return v >= (1L << 25) ? v - (1L << 26) : v;
    }

    public static long y(long packed) {
        long v = packed & 0xFFFL;
        return v >= (1L << 11) ? v - (1L << 12) : v;
    }

    public static long z(long packed) {
        long v = (packed >> 12) & 0x3FFFFFFL;
        return v >= (1L << 25) ? v - (1L << 26) : v;
    }
}
