package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class AnnotationStoreTest {

    @Test
    void createDeleteMoveRotate() {
        AnnotationStore store = new AnnotationStore();
        UUID id = UUID.randomUUID();
        assertTrue(store.create(new AnnotationStore.Annotation(
                id, AnnotationStore.Type.TEXT, "hello", 1, 2, 3, "")));
        store.move(id, 4, 5, 6);
        assertEquals(4, store.get(id).x());
        store.rotate(id, 1);
        assertEquals(-6, store.get(id).x());
        assertTrue(store.delete(id));
        assertFalse(store.delete(id));
    }

    @Test
    void imageHostAllowList() {
        AnnotationStore store = new AnnotationStore();
        UUID id = UUID.randomUUID();
        assertFalse(store.create(new AnnotationStore.Annotation(
                id, AnnotationStore.Type.IMAGE, "img", 0, 0, 0, "evil.example")));
        store.allowImageHost("cdn.example");
        assertTrue(store.create(new AnnotationStore.Annotation(
                id, AnnotationStore.Type.IMAGE, "img", 0, 0, 0, "cdn.example")));
    }

    @Test
    void clearAll() {
        AnnotationStore store = new AnnotationStore();
        store.create(new AnnotationStore.Annotation(
                UUID.randomUUID(), AnnotationStore.Type.BOX, "b", 0, 0, 0, ""));
        store.clearAll();
        assertEquals(0, store.size());
    }
}
