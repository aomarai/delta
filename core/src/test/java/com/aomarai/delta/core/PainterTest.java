package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class PainterTest {

    private static ChunkedBlockRegion region() {
        return new ChunkedBlockRegion(-4, -4, -4, 4, 4, 4);
    }

    @Test
    void brushPaintsSphere() {
        ChunkedBlockRegion region = region();
        Painter.brush(region, 0, 0, 0, BrushShape.SPHERE, 1.0, 7, Painter.FULL);
        assertTrue(region.nonEmptyCount() > 0);
        assertEquals(7, region.get(0, 0, 0));
    }

    @Test
    void typeReplaceOnlyMatches() {
        ChunkedBlockRegion region = region();
        Painter.brushTypeReplace(region, 0, 0, 0, BrushShape.SPHERE, 1.0, 9,
                Painter.FULL, p -> 1, id -> id == 1);
        assertEquals(9, region.get(0, 0, 0));
        ChunkedBlockRegion other = region();
        Painter.brushTypeReplace(other, 0, 0, 0, BrushShape.SPHERE, 1.0, 9,
                Painter.FULL, p -> 2, id -> id == 1);
        assertEquals(ChunkedBlockRegion.EMPTY, other.get(0, 0, 0));
    }

    @Test
    void noiseIsDeterministic() {
        ChunkedBlockRegion a = region();
        ChunkedBlockRegion b = region();
        Painter.noise(a, 0, 0, 0, 2.0, List.of(1, 2, 3), 42);
        Painter.noise(b, 0, 0, 0, 2.0, List.of(1, 2, 3), 42);
        assertEquals(a.get(1, 1, 1), b.get(1, 1, 1));
    }

    @Test
    void gradientSplitsByHeight() {
        ChunkedBlockRegion region = region();
        Painter.gradient(region, 0, 0, 0, 2.0, 1, 2);
        assertEquals(1, region.get(0, -1, 0));
        assertEquals(2, region.get(0, 1, 0));
    }

    @Test
    void scriptBrushEvaluates() {
        ChunkedBlockRegion region = region();
        Painter.script(region, 0, 0, 0, 1.0, 5, Expression.parse("falloff"));
        assertEquals(5, region.get(0, 0, 0)); // falloff 1.0 at center
    }

    @Test
    void expressionArithmetic() {
        Expression expr = Expression.parse("x * 2 + sin(y)");
        double v = expr.evaluate(new Expression.Context(3, 0, 0, 0, 0));
        assertEquals(6.0, v, 1e-9);
        Expression min = Expression.parse("min(x, y)");
        assertEquals(1.0, min.evaluate(new Expression.Context(3, 1, 0, 0, 0)));
    }
}
