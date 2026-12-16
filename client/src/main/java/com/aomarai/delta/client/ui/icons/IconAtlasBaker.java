package com.aomarai.delta.client.ui.icons;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import javax.imageio.ImageIO;

/**
 * BUILD-TIME ONLY — never loaded at runtime. Invoked by the
 * {@code :client:bakeIcons} Gradle task (§32.5 "icon atlas generated at
 * build time from vector sources"): rasterizes every {@code client/icons/}
 * source at the two baked sizes (16 and 32 logical px, §32.5), shelf-packs
 * them into one ARGB atlas PNG plus a JSON index the runtime
 * {@link IconAtlas} reads.
 *
 * <p>Deterministic by construction: sources are processed in name order
 * and the shelf packer has no randomness — the same sources bake to the
 * same bytes on every platform.
 *
 * <p>Usage: {@code IconAtlasBaker <srcDir> <atlasPng> <indexJson>}.
 * The AWT classes here are the build toolchain's, not the game's —
 * nothing in the runtime path touches them.
 */
public final class IconAtlasBaker {

    /** The two baked sizes (§32.5 "two sizes"). */
    public static final int[] SIZES = {16, 32};

    /** Atlas canvas width; the shelf packer grows the height as needed. */
    public static final int ATLAS_WIDTH = 256;

    /** Stroke color baked into the atlas (tinted at draw time by the UI). */
    public static final int BAKE_COLOR = 0xFFFFFFFF;

    private IconAtlasBaker() {}

    public static void main(String[] args) {
        if (args.length != 3) {
            System.err.println("usage: IconAtlasBaker <srcDir> <atlasPng> <indexJson>");
            System.exit(2);
        }
        try {
            bake(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]));
        } catch (Exception e) {
            e.printStackTrace();
            System.exit(1);
        }
    }

    /** Bake every source in {@code srcDir} into the PNG + index pair. */
    public static void bake(Path srcDir, Path atlasPng, Path indexJson)
            throws IOException {
        List<IconSource> sources = loadSources(srcDir);
        List<Placement> placements = new ArrayList<>();
        int atlasHeight = 0;
        for (IconSource source : sources) {
            for (int size : SIZES) {
                int[] pixels = IconRasterizer.rasterize(source, size, BAKE_COLOR);
                placements.add(new Placement(source.name(), size, pixels));
            }
        }
        // Shelf packing in deterministic order (sources sorted, sizes ascending).
        int cursorX = 0;
        int shelfTop = 0;
        int shelfHeight = 0;
        for (Placement p : placements) {
            if (cursorX > 0 && cursorX + p.size > ATLAS_WIDTH) {
                shelfTop += shelfHeight;
                cursorX = 0;
                shelfHeight = 0;
            }
            p.x = cursorX;
            p.y = shelfTop;
            cursorX += p.size;
            shelfHeight = Math.max(shelfHeight, p.size);
        }
        int totalHeight = Math.max(1, shelfTop + shelfHeight);

        int[] atlas = new int[ATLAS_WIDTH * totalHeight];
        for (Placement p : placements) {
            for (int row = 0; row < p.size; row++) {
                System.arraycopy(p.pixels, row * p.size,
                        atlas, (p.y + row) * ATLAS_WIDTH + p.x, p.size);
            }
        }

        Files.createDirectories(atlasPng.getParent());
        BufferedImage image = new BufferedImage(ATLAS_WIDTH, totalHeight,
                BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, ATLAS_WIDTH, totalHeight, atlas, 0, ATLAS_WIDTH);
        ImageIO.write(image, "png", atlasPng.toFile());

        Files.createDirectories(indexJson.getParent());
        Files.writeString(indexJson, indexJson(sources.size(), totalHeight,
                placements), StandardCharsets.UTF_8);
        System.out.println("icon atlas baked: " + sources.size() + " sources × "
                + SIZES.length + " sizes → " + atlasPng + " ("
                + ATLAS_WIDTH + "x" + totalHeight + ")");
    }

    /** Sources in file-name order — determinism starts here. */
    static List<IconSource> loadSources(Path srcDir) throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Files.list(srcDir)) {
            files = walk.filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        }
        List<IconSource> sources = new ArrayList<>(files.size());
        for (Path f : files) {
            sources.add(IconSourceCodec.parse(
                    Files.readString(f, StandardCharsets.UTF_8),
                    f.getFileName().toString()));
        }
        return sources;
    }

    static String indexJson(int sourceCount, int atlasHeight,
            List<Placement> placements) {
        JsonObject out = new JsonObject();
        out.addProperty("sourceCount", sourceCount);
        out.addProperty("atlasWidth", ATLAS_WIDTH);
        out.addProperty("atlasHeight", atlasHeight);
        JsonArray icons = new JsonArray();
        for (Placement p : placements) {
            JsonObject o = new JsonObject();
            o.addProperty("name", p.name);
            o.addProperty("size", p.size);
            o.addProperty("x", p.x);
            o.addProperty("y", p.y);
            o.addProperty("w", p.size);
            o.addProperty("h", p.size);
            icons.add(o);
        }
        out.add("icons", icons);
        return out.toString();
    }

    /** One baked icon's atlas rect plus its pixels. */
    static final class Placement {
        final String name;
        final int size;
        final int[] pixels;
        int x;
        int y;

        Placement(String name, int size, int[] pixels) {
            this.name = name;
            this.size = size;
            this.pixels = pixels;
        }
    }

}
