package com.aomarai.delta.core;

import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * Mask text ↔ tree converter (M15, #283): serializes a {@link Mask}
 * tree back to the command language parsed by {@link MaskParser}.
 * Covers the element types the parser produces; scripted elements are
 * emitted as {@code script(...)} placeholders for the editor.
 */
@NullMarked
public final class MaskTextConverter {

    private MaskTextConverter() {}

    /** Serialize a mask tree to command-string form. */
    public static String toCmdString(Mask mask) {
        if (mask instanceof Mask.Always) {
            return "selected";
        }
        if (mask instanceof Mask.Never) {
            return "!selected";
        }
        if (mask instanceof Mask.And and) {
            return join(and.children(), " and ");
        }
        if (mask instanceof Mask.Or or) {
            return join(or.children(), " or ");
        }
        if (mask instanceof Mask.Not not) {
            return "!(" + toCmdString(not.child()) + ")";
        }
        if (mask instanceof Mask.Offset offset) {
            return "offset(" + offset.dx() + ", " + offset.dy() + ", " + offset.dz() + ") {"
                    + toCmdString(offset.child()) + "}";
        }
        if (mask instanceof Mask.Angle angle) {
            return "angle = " + angle.degrees();
        }
        if (mask instanceof Mask.Near near) {
            return "near = " + near.radius();
        }
        if (mask instanceof Mask.Block block) {
            return "block = " + block.id();
        }
        if (mask instanceof Mask.BlockCondition condition) {
            return "block " + (condition.negated() ? "!=" : "=") + " [" + String.join(", ", condition.ids()) + "]";
        }
        if (mask instanceof Mask.Coordinate) {
            return "x = 0";
        }
        if (mask instanceof Mask.World) {
            return "surface";
        }
        return "script(...)";
    }

    private static String join(List<Mask> children, String separator) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < children.size(); i++) {
            if (i > 0) {
                out.append(separator);
            }
            out.append(toCmdString(children.get(i)));
        }
        return "(" + out + ")";
    }
}
