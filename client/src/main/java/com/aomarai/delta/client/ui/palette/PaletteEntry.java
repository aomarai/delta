package com.aomarai.delta.client.ui.palette;

import java.util.List;

/**
 * One searchable block row in the block palette (§32.7 "Block palette:
 * Search, tags, favorites, recent blocks... eyedropper", design doc lines
 * 4270-4278). Pure data — the MC-facing enumeration that feeds entries
 * from {@code BuiltInRegistries} lives in the game-facing layer; this
 * record is the palette's search vocabulary only.
 *
 * <p>{@code id} is the wire identifier used by favorites, recents and the
 * grid selection: a {@code BlockDescriptor} name such as
 * {@code "minecraft:stone"}, or a property-carrying descriptor such as
 * {@code "minecraft:furnace[facing=north]"}. {@code name} is the display
 * string shown in the grid (a translation key or resolved label — the
 * palette treats it as opaque text for search and never concatenates it).
 * {@code tags} are tag keys such as {@code "#minecraft:rails"}; the
 * palette filters and groups by them (§32.7 "tags").
 *
 * <p>Canonicalization: {@code id} and {@code name} must be non-null and
 * non-empty ({@link IllegalArgumentException} otherwise); a null {@code
 * tags} list is treated as empty; a null element inside {@code tags} is
 * rejected with {@link IllegalArgumentException}. The stored tag list is
 * unmodifiable.
 */
public record PaletteEntry(String id, String name, List<String> tags) {

    public PaletteEntry {
        if (id == null || id.isEmpty()) {
            throw new IllegalArgumentException("palette entry id must not be null or empty");
        }
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("palette entry name must not be null or empty");
        }
        if (tags == null) {
            tags = List.of();
        } else {
            for (String tag : tags) {
                if (tag == null) {
                    throw new IllegalArgumentException("palette entry tag must not be null: " + id);
                }
            }
            tags = List.copyOf(tags);
        }
    }
}
