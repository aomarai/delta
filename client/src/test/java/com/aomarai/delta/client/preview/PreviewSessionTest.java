package com.aomarai.delta.client.preview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.Selection;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * §5.5 operation-state semantics: setting an operation builds the outline
 * and marks the counts dirty; publishing clears dirty; clearing resets
 * everything; markDirty is inert without an operation.
 */
class PreviewSessionTest {

    private static PreviewOp demoOperation() {
        return new FillPreviewOp(new FillOperation(BlockDescriptor.of("minecraft:stone"),
                Selection.box(0, 0, 0, 1, 1, 1), 0L));
    }

    @Test
    void setOperationMarksDirtyAndBuildsOutline() {
        PreviewSession session = new PreviewSession();
        PreviewOp operation = demoOperation();

        session.setOperation(operation);

        assertSame(operation, session.operation());
        assertNotNull(session.outline());
        assertTrue(session.isDirty());
        assertNull(session.counts());
    }

    @Test
    void publishCountsClearsDirty() {
        PreviewSession session = new PreviewSession();
        session.setOperation(demoOperation());

        session.publishCounts(new PreviewCounts.Counts(3, 1));

        assertFalse(session.isDirty());
        assertEquals(new PreviewCounts.Counts(3, 1), session.counts());
    }

    @Test
    void displayOutlinesReplaceWholesaleAndDefaultEmpty() {
        PreviewSession session = new PreviewSession();
        assertTrue(session.displayOutlines().isEmpty());

        session.setDisplayOutlines(List.of(Selection.box(0, 0, 0, 3, 3, 3)));
        assertEquals(1, session.displayOutlines().size());

        session.setDisplayOutlines(List.of(Selection.box(8, 8, 8, 9, 9, 9),
                Selection.box(20, 20, 20, 21, 21, 21)));
        assertEquals(2, session.displayOutlines().size());

        session.setDisplayOutlines(List.of());
        assertTrue(session.displayOutlines().isEmpty());
    }

    @Test
    void markDirtyIsInertWithoutOperation() {
        PreviewSession session = new PreviewSession();

        session.markDirty();

        assertFalse(session.isDirty());
    }

    @Test
    void clearingResetsAllState() {
        PreviewSession session = new PreviewSession();
        session.setOperation(demoOperation());
        session.publishCounts(new PreviewCounts.Counts(2, 0));

        session.setOperation(null);

        assertNull(session.operation());
        assertNull(session.outline());
        assertNull(session.counts());
        assertFalse(session.isDirty());
    }
}
