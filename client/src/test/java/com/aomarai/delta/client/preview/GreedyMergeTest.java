package com.aomarai.delta.client.preview;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * §5.2 Level 2 greedy merge: collinear runs collapse, separate lines and
 * directions stay apart, L-shapes never over-merge into a rectangle, and
 * vertex expansion anchors on the face plane.
 */
class GreedyMergeTest {

    private static GhostFace up(long x, long y, long z) {
        return new GhostFace(x, y, z, GhostDirection.UP);
    }

    private static GhostFace north(long x, long y, long z) {
        return new GhostFace(x, y, z, GhostDirection.NORTH);
    }

    private static GhostFace west(long x, long y, long z) {
        return new GhostFace(x, y, z, GhostDirection.WEST);
    }

    private static GhostFace down(long x, long y, long z) {
        return new GhostFace(x, y, z, GhostDirection.DOWN);
    }

    @Test
    void singleFaceBecomesAUnitQuad() {
        List<GhostQuad> quads = GreedyMerge.merge(List.of(up(3, 4, 5)));

        assertEquals(List.of(new GhostQuad(3, 4, 5, GhostDirection.UP, 1, 1)), quads);
    }

    @Test
    void collinearRunMergesAlongTheUAxis() {
        List<GhostQuad> quads = GreedyMerge.merge(
                List.of(up(0, 10, 0), up(1, 10, 0), up(2, 10, 0)));

        assertEquals(List.of(new GhostQuad(0, 10, 0, GhostDirection.UP, 3, 1)), quads);
    }

    @Test
    void adjacentLinesMergeAcrossTheVAxist() {
        // Pass 2's job: equal spans on adjacent lines combine into one quad.
        List<GhostQuad> quads = GreedyMerge.merge(
                List.of(up(0, 10, 0), up(0, 10, 1)));

        assertEquals(List.of(new GhostQuad(0, 10, 0, GhostDirection.UP, 1, 2)), quads);
    }

    @Test
    void nonAdjacentLinesStaySeparate() {
        List<GhostQuad> quads = GreedyMerge.merge(
                List.of(up(0, 10, 0), up(0, 10, 2)));

        assertEquals(2, quads.size());
        assertEquals(new GhostQuad(0, 10, 0, GhostDirection.UP, 1, 1), quads.get(0));
        assertEquals(new GhostQuad(0, 10, 2, GhostDirection.UP, 1, 1), quads.get(1));
    }

    @Test
    void lShapeDoesNotOverMerge() {
        List<GhostQuad> quads = GreedyMerge.merge(
                List.of(up(0, 10, 0), up(1, 10, 0), up(1, 10, 1)));

        assertEquals(2, quads.size());
        assertEquals(new GhostQuad(0, 10, 0, GhostDirection.UP, 2, 1), quads.get(0));
        assertEquals(new GhostQuad(1, 10, 1, GhostDirection.UP, 1, 1), quads.get(1));
    }

    @Test
    void twoByTwoBlockMergesIntoOneQuad() {
        List<GhostQuad> quads = GreedyMerge.merge(List.of(
                up(0, 10, 0), up(1, 10, 0), up(0, 10, 1), up(1, 10, 1)));

        assertEquals(List.of(new GhostQuad(0, 10, 0, GhostDirection.UP, 2, 2)), quads);
    }

    @Test
    void differentDirectionsStaySeparate() {
        List<GhostQuad> quads = GreedyMerge.merge(
                List.of(up(0, 10, 0), north(0, 10, 0)));

        assertEquals(2, quads.size());
    }

    @Test
    void differentPlanesStaySeparate() {
        // Same direction and line, different plane coordinate (z): two
        // parallel walls never merge.
        List<GhostQuad> quads = GreedyMerge.merge(
                List.of(north(0, 4, 0), north(0, 4, 7)));

        assertEquals(2, quads.size());
    }

    @Test
    void northMergeKeepsTheRealBlockCoordinates() {
        // Negative-normal directions: the merged quad must carry the real
        // block coordinates — a signed plane projection would mirror them
        // (NORTH at z=7 must NOT come back at z=-7).
        assertEquals(List.of(new GhostQuad(0, 4, 7, GhostDirection.NORTH, 1, 1)),
                GreedyMerge.merge(List.of(north(0, 4, 7))));
        assertEquals(List.of(new GhostQuad(0, 4, 7, GhostDirection.NORTH, 2, 1)),
                GreedyMerge.merge(List.of(north(0, 4, 7), north(1, 4, 7))));
    }

    @Test
    void westMergeKeepsTheRealBlockCoordinates() {
        // WEST: U=+Z (along), V=+Y (line), plane = x — a run merged along z.
        assertEquals(List.of(new GhostQuad(0, 4, 7, GhostDirection.WEST, 2, 1)),
                GreedyMerge.merge(List.of(west(0, 4, 7), west(0, 4, 8))));
    }

    @Test
    void downMergeKeepsTheRealBlockCoordinates() {
        // DOWN: U=+X (along), V=+Z (line), plane = y — a run merged along x.
        assertEquals(List.of(new GhostQuad(3, 2, 4, GhostDirection.DOWN, 2, 1)),
                GreedyMerge.merge(List.of(down(3, 2, 4), down(4, 2, 4))));
    }

    @Test
    void upQuadVerticesAnchorOnTheUpperFacePlane() {
        GhostQuad quad = new GhostQuad(3, 4, 5, GhostDirection.UP, 2, 1);

        // Anchor y = 4 + 1 (normal +Y): c0, c1=+U·w, c2=c1+V·h, c3=+V·h.
        assertArrayEquals(new float[] {
                3f, 5f, 5f,
                5f, 5f, 5f,
                5f, 5f, 6f,
                3f, 5f, 6f,
        }, quad.vertices());
    }

    @Test
    void northQuadVerticesAnchorOnTheMinZFacePlane() {
        GhostQuad quad = new GhostQuad(3, 4, 5, GhostDirection.NORTH, 2, 2);

        // Anchor z = 5 (normal −Z sits at the block's min corner plane).
        assertArrayEquals(new float[] {
                3f, 4f, 5f,
                5f, 4f, 5f,
                5f, 6f, 5f,
                3f, 6f, 5f,
        }, quad.vertices());
    }

    @Test
    void mergeIsStableForRepeatedInput() {
        List<GhostFace> faces = List.of(
                up(1, 2, 3), up(0, 2, 3), up(2, 2, 3), up(0, 2, 4));

        assertEquals(GreedyMerge.merge(faces), GreedyMerge.merge(faces));
    }
}
