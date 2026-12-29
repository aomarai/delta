package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Builder tools (M12, #238): move, clone, stack, smear, extrude,
 * erase, mirror — transforms over a selection snapshot
 * ({@link ChunkedBlockRegion}). Flags: copy-air, copy-entities,
 * keep-existing. Pure: the server applies the result through the
 * op pipeline.
 */
@NullMarked
public final class BuilderOps {

    private BuilderOps() {}

    /** Builder flags. */
    public static final int COPY_AIR = 1;
    public static final int COPY_ENTITIES = 2;
    public static final int KEEP_EXISTING = 4;

    /** Copy {@code source} into {@code dest} at an offset. */
    public static void move(ChunkedBlockRegion source, ChunkedBlockRegion dest,
            int dx, int dy, int dz, int flags) {
        for (int x = (int) source.minX(); x <= source.maxX(); x++) {
            for (int y = (int) source.minY(); y <= source.maxY(); y++) {
                for (int z = (int) source.minZ(); z <= source.maxZ(); z++) {
                    int id = source.get(x, y, z);
                    if (id == ChunkedBlockRegion.EMPTY && (flags & COPY_AIR) == 0) {
                        continue;
                    }
                    if ((flags & KEEP_EXISTING) != 0
                            && dest.get(x + dx, y + dy, z + dz) != ChunkedBlockRegion.EMPTY) {
                        continue;
                    }
                    dest.set(x + dx, y + dy, z + dz, id);
                }
            }
        }
    }

    /** Clone: copy the source at an offset (alias of move). */
    public static void clone(ChunkedBlockRegion source, ChunkedBlockRegion dest,
            int dx, int dy, int dz, int flags) {
        move(source, dest, dx, dy, dz, flags);
    }

    /** Stack: repeat the source {@code times} along an axis. */
    public static void stack(ChunkedBlockRegion source, ChunkedBlockRegion dest,
            int axis, int times, int flags) {
        for (int t = 0; t < times; t++) {
            int dx = axis == 0 ? t * ((int) source.maxX() - (int) source.minX() + 1) : 0;
            int dy = axis == 1 ? t * ((int) source.maxY() - (int) source.minY() + 1) : 0;
            int dz = axis == 2 ? t * ((int) source.maxZ() - (int) source.minZ() + 1) : 0;
            move(source, dest, dx, dy, dz, flags);
        }
    }

    /** Smear: stretch the source along an axis by {@code factor}. */
    public static void smear(ChunkedBlockRegion source, ChunkedBlockRegion dest,
            int axis, double factor, int flags) {
        for (int x = (int) source.minX(); x <= source.maxX(); x++) {
            for (int y = (int) source.minY(); y <= source.maxY(); y++) {
                for (int z = (int) source.minZ(); z <= source.maxZ(); z++) {
                    int id = source.get(x, y, z);
                    if (id == ChunkedBlockRegion.EMPTY && (flags & COPY_AIR) == 0) {
                        continue;
                    }
                    int nx = axis == 0 ? (int) Math.round(x * factor) : x;
                    int ny = axis == 1 ? (int) Math.round(y * factor) : y;
                    int nz = axis == 2 ? (int) Math.round(z * factor) : z;
                    dest.set(nx, ny, nz, id);
                }
            }
        }
    }

    /** Extrude: push every cell outward along the dominant axis by {@code amount}. */
    public static void extrude(ChunkedBlockRegion source, ChunkedBlockRegion dest,
            int axis, int amount, int flags) {
        for (int x = (int) source.minX(); x <= source.maxX(); x++) {
            for (int y = (int) source.minY(); y <= source.maxY(); y++) {
                for (int z = (int) source.minZ(); z <= source.maxZ(); z++) {
                    int id = source.get(x, y, z);
                    if (id == ChunkedBlockRegion.EMPTY && (flags & COPY_AIR) == 0) {
                        continue;
                    }
                    int nx = axis == 0 ? x + amount : x;
                    int ny = axis == 1 ? y + amount : y;
                    int nz = axis == 2 ? z + amount : z;
                    dest.set(nx, ny, nz, id);
                }
            }
        }
    }

    /** Erase: clear the box in {@code dest}. */
    public static void erase(ChunkedBlockRegion dest, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    dest.set(x, y, z, ChunkedBlockRegion.EMPTY);
                }
            }
        }
    }

    /** Mirror: reflect the source across an axis plane into {@code dest}. */
    public static void mirror(ChunkedBlockRegion source, ChunkedBlockRegion dest,
            int axis, int plane, int flags) {
        for (int x = (int) source.minX(); x <= source.maxX(); x++) {
            for (int y = (int) source.minY(); y <= source.maxY(); y++) {
                for (int z = (int) source.minZ(); z <= source.maxZ(); z++) {
                    int id = source.get(x, y, z);
                    if (id == ChunkedBlockRegion.EMPTY && (flags & COPY_AIR) == 0) {
                        continue;
                    }
                    int nx = axis == 0 ? 2 * plane - x : x;
                    int ny = axis == 1 ? 2 * plane - y : y;
                    int nz = axis == 2 ? 2 * plane - z : z;
                    dest.set(nx, ny, nz, id);
                }
            }
        }
    }
}
