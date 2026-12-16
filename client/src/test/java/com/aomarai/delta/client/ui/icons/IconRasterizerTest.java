package com.aomarai.delta.client.ui.icons;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The monoline rasterizer geometry (§32.5 "original monoline icon set
 * at two sizes") — pure pixel assertions, no image libraries.
 */
class IconRasterizerTest {

    private static final int WHITE = 0xFFFFFFFF;

    private static IconSource line(int[] points) {
        return new IconSource("t", 16, List.of(points));
    }

    @Test
    void horizontalLineHitsItsEndpointsAndMiddle() {
        int[] pixels = IconRasterizer.rasterize(line(new int[] {2, 8, 14, 8}),
                16, WHITE);
        assertEquals(WHITE, pixels[8 * 16 + 2]);
        assertEquals(WHITE, pixels[8 * 16 + 8]);
        assertEquals(WHITE, pixels[8 * 16 + 14]);
        assertEquals(0, pixels[2 * 16 + 2], "off-line pixel stays transparent");
    }

    @Test
    void diagonalLineIsContinuous() {
        int[] pixels = IconRasterizer.rasterize(line(new int[] {0, 0, 15, 15}),
                16, WHITE);
        int set = 0;
        for (int i = 0; i < pixels.length; i++) {
            if (pixels[i] != 0) {
                set++;
            }
        }
        assertTrue(set >= 16, "a 16px diagonal must stamp at least 16 px, got " + set);
        assertEquals(WHITE, pixels[7 * 16 + 7]);
        assertEquals(WHITE, pixels[0]);
        assertEquals(WHITE, pixels[15 * 16 + 15]);
    }

    @Test
    void brushScalesWithSize() {
        // 16px → 1px brush (single row); 32px → 2px brush (two rows).
        int[] small = IconRasterizer.rasterize(line(new int[] {0, 8, 15, 8}), 16, WHITE);
        int[] large = IconRasterizer.rasterize(line(new int[] {0, 8, 15, 8}), 32, WHITE);
        int rowsSmall = rowsTouching(small, 16, 8);
        int rowsLarge = rowsTouching(large, 32, 16);
        assertEquals(1, rowsSmall);
        assertEquals(2, rowsLarge);
    }

    @Test
    void scalesGridCoordinatesToSize() {
        // Grid 16 → size 32: the y=8 line lands on row 16.
        int[] pixels = IconRasterizer.rasterize(line(new int[] {0, 8, 15, 8}), 32, WHITE);
        assertEquals(WHITE, pixels[16 * 32 + 0]);
    }

    @Test
    void rejectsNonPositiveSize() {
        assertThrows(IllegalArgumentException.class,
                () -> IconRasterizer.rasterize(line(new int[] {0, 0, 1, 1}), 0, WHITE));
    }

    private static int rowsTouching(int[] pixels, int size, int row) {
        int rows = 0;
        for (int r = row - 2; r <= row + 2; r++) {
            if (r < 0 || r >= size) {
                continue;
            }
            boolean any = false;
            for (int c = 0; c < size; c++) {
                if (pixels[r * size + c] != 0) {
                    any = true;
                    break;
                }
            }
            if (any) {
                rows++;
            }
        }
        return rows;
    }

    @Test
    void sourceCodecParsesAndRejects() {
        IconSource source = IconSourceCodec.parse(
                "{\"name\": \"t\", \"grid\": 16, \"strokes\": [[1, 2, 3, 4]]}",
                "t.json");
        assertEquals("t", source.name());
        assertEquals(16, source.grid());
        assertEquals(1, source.strokes().size());

        assertMalformed("{\"name\": \"t\", \"grid\": 16, \"strokes\": [[1, 2, 3]]}",
                "odd point count");
        assertMalformed("{\"name\": \"t\", \"grid\": 16, \"strokes\": [[-1, 0, 2, 2]]}",
                "point off the grid");
        assertMalformed("{\"name\": \"t\", \"grid\": 16}", "missing strokes");
        assertMalformed("{", "not JSON");
        assertMalformed("{\"name\": \"t\", \"grid\": 0, \"strokes\": [[0,0,1,1]]}",
                "zero grid");
    }

    @Test
    void atlasIndexParsesAndFinds() {
        IconAtlas.Atlas atlas = IconAtlas.parse("""
                {"atlasWidth": 64, "atlasHeight": 32, "icons": [
                  {"name": "fill", "size": 16, "x": 0, "y": 0, "w": 16, "h": 16},
                  {"name": "fill", "size": 32, "x": 16, "y": 0, "w": 32, "h": 32}
                ]}
                """);
        assertEquals(64, atlas.width());
        assertEquals(2, atlas.icons().size());
        assertEquals(0, atlas.find("fill", 16).orElseThrow().x());
        assertEquals(16, atlas.find("fill", 32).orElseThrow().x());
        assertTrue(atlas.find("fill", 64).isEmpty());
        assertTrue(atlas.find("nope", 16).isEmpty());
    }

    @Test
    void atlasIndexRejectsDuplicatesAndGarbage() {
        DeltaException dup = assertThrows(DeltaException.class, () -> IconAtlas.parse(
                "{\"atlasWidth\": 64, \"atlasHeight\": 32, \"icons\": ["
                        + "{\"name\": \"a\", \"size\": 16, \"x\": 0, \"y\": 0, \"w\": 16, \"h\": 16},"
                        + "{\"name\": \"a\", \"size\": 16, \"x\": 16, \"y\": 0, \"w\": 16, \"h\": 16}]}"));
        assertEquals(ErrorCode.E_MALFORMED, dup.code());
        assertThrows(DeltaException.class, () -> IconAtlas.parse("{\"icons\": []}"));
    }

    @Test
    void bakedAtlasFromBuildIsPresent() {
        // The :client:bakeIcons Gradle task bakes client/icons/ before
        // processResources — the test classpath must carry the index.
        IconAtlas.Atlas atlas = IconAtlas.loadBaked();
        assertTrue(atlas.icons().size() >= 10,
                "5 sources × 2 sizes baked, got " + atlas.icons().size());
        assertTrue(atlas.find("fill", 16).isPresent());
        assertTrue(atlas.find("replace", 32).isPresent());
        assertTrue(atlas.find("undo", 16).isPresent());
    }

    private static void assertMalformed(String json, String what) {
        DeltaException e = assertThrows(DeltaException.class,
                () -> IconSourceCodec.parse(json, "t.json"), what);
        assertEquals(ErrorCode.E_MALFORMED, e.code());
    }
}
