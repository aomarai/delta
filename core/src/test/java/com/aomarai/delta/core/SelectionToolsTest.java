package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class SelectionToolsTest {

    @Test
    void polygonPrismFillsTriangle() {
        PositionSet prism = PolygonPrism.rasterize(
                List.of(new int[]{0, 0}, new int[]{2, 0}, new int[]{0, 2}), 0, 0);
        assertEquals(6, prism.size()); // (0,0),(1,0),(2,0),(0,1),(1,1),(0,2)
    }

    @Test
    void selectionHistoryUndoRedo() {
        SelectionHistory history = new SelectionHistory(10);
        PositionSet a = new PositionSet();
        a.add(0, 0, 0);
        PositionSet b = new PositionSet();
        b.add(1, 1, 1);
        history.push(a);
        history.push(b);
        @Nullable PositionSet undone = history.undo();
        assertEquals(1, undone == null ? -1 : undone.size());
        @Nullable PositionSet redone = history.redo();
        assertEquals(1, redone == null ? -1 : redone.size());
    }

    @Test
    void rulerMeasures() {
        Ruler.Measurement m = Ruler.measure(0, 0, 0, 3, 4, 0);
        assertEquals(5.0, m.euclidean());
        assertEquals(7, m.manhattan());
    }
}
