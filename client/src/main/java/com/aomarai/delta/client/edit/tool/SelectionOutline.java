package com.aomarai.delta.client.edit.tool;

import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.NullMarked;

/**
 * Live box outline (M12, #233): draws the 12 edges of a box
 * selection with {@code Gizmos.line} so the outline follows the
 * drag in real time.
 */
@NullMarked
public final class SelectionOutline {

    private static final int COLOR = 0xFFFFFFFF;

    private SelectionOutline() {}

    /** Draw the outline of the box at its block corners. */
    public static void draw(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        Vec3 a = new Vec3(minX, minY, minZ);
        Vec3 b = new Vec3(maxX + 1.0, maxY + 1.0, maxZ + 1.0);
        Vec3 ax = new Vec3(b.x, a.y, a.z);
        Vec3 ay = new Vec3(a.x, b.y, a.z);
        Vec3 az = new Vec3(a.x, a.y, b.z);
        Vec3 bx = new Vec3(b.x, a.y, b.z);
        Vec3 by = new Vec3(a.x, b.y, b.z);
        Vec3 bz = new Vec3(b.x, b.y, a.z);
        Gizmos.line(a, ax, COLOR);
        Gizmos.line(a, ay, COLOR);
        Gizmos.line(a, az, COLOR);
        Gizmos.line(ax, bx, COLOR);
        Gizmos.line(ax, bz, COLOR);
        Gizmos.line(ay, by, COLOR);
        Gizmos.line(ay, bz, COLOR);
        Gizmos.line(az, bx, COLOR);
        Gizmos.line(az, by, COLOR);
        Gizmos.line(b, bx, COLOR);
        Gizmos.line(b, by, COLOR);
        Gizmos.line(b, bz, COLOR);
    }
}
