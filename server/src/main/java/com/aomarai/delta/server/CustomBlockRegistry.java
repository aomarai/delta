package com.aomarai.delta.server;

import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

/**
 * Custom block registry (M13, #243): custom blocks with
 * placement logic — facing-clicked (face the clicked block's
 * face) and facing-clicked-opposite (face away from it).
 */
@NullMarked
public final class CustomBlockRegistry {

    /** Placement logic for a custom block. */
    public enum Placement {
        FACING_CLICKED,
        FACING_CLICKED_OPPOSITE
    }

    /** A custom block definition. */
    public record CustomBlock(String id, Placement placement) {}

    private final Map<String, CustomBlock> blocks = new HashMap<>();

    /** Register a custom block; false when the id is taken. */
    public boolean register(CustomBlock block) {
        return blocks.putIfAbsent(block.id(), block) == null;
    }

    public CustomBlock get(String id) {
        return blocks.get(id);
    }

    /** The facing direction for a placement on a face. */
    public static String facingFor(Placement placement, String clickedFace) {
        if (placement == Placement.FACING_CLICKED_OPPOSITE) {
            return switch (clickedFace) {
                case "north" -> "south";
                case "south" -> "north";
                case "east" -> "west";
                case "west" -> "east";
                case "up" -> "down";
                case "down" -> "up";
                default -> clickedFace;
            };
        }
        return clickedFace;
    }
}
