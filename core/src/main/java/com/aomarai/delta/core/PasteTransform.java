package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Paste transform math (M15, #280): quarter-turn rotation around Y,
 * axis flip, and integer scaling, applied to a source region's local
 * coordinates. The transform is pure and deterministic; the paste
 * engine applies it when emitting the forward {@link BlockBuffer}.
 * Four quarter turns is the identity (property law).
 */
@NullMarked
public record PasteTransform(int quarterTurns, int flipAxis, int scaleX, int scaleY, int scaleZ) {

    /** Identity transform. */
    public static final PasteTransform IDENTITY = new PasteTransform(0, -1, 1, 1, 1);

    public PasteTransform {
        if (quarterTurns < 0 || quarterTurns > 3) {
            throw new IllegalArgumentException("quarterTurns must be 0..3");
        }
        if (flipAxis < -1 || flipAxis > 2) {
            throw new IllegalArgumentException("flipAxis must be -1 (none), 0 (x), 1 (y), or 2 (z)");
        }
        if (scaleX < 1 || scaleY < 1 || scaleZ < 1) {
            throw new IllegalArgumentException("scales must be >= 1");
        }
    }

    /** Transform a local coordinate in a region of size {@code w × h × d}. */
    public int[] transform(int x, int y, int z, int w, int h, int d) {
        int rx = x;
        int ry = y;
        int rz = z;
        int rw = w;
        int rd = d;
        for (int i = 0; i < quarterTurns; i++) {
            int nx = rz;
            int nz = rw - 1 - rx;
            rx = nx;
            rz = nz;
            int tmp = rw;
            rw = rd;
            rd = tmp;
        }
        if (flipAxis == 0) {
            rx = rw - 1 - rx;
        } else if (flipAxis == 1) {
            ry = h - 1 - ry;
        } else if (flipAxis == 2) {
            rz = rd - 1 - rz;
        }
        return new int[]{rx * scaleX, ry * scaleY, rz * scaleZ};
    }

    /** Transformed size of a region. */
    public int[] size(int w, int h, int d) {
        int rw = (quarterTurns % 2 == 1) ? d : w;
        int rd = (quarterTurns % 2 == 1) ? w : d;
        return new int[]{rw * scaleX, h * scaleY, rd * scaleZ};
    }
}
