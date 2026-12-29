package com.aomarai.delta.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.NullMarked;

/**
 * Annotations (M14, #246): server-persisted annotation data keyed
 * by UUID, with a byte-tagged action protocol (create/delete/move/
 * clear-all/rotate), five types (text/box/line/freehand/image),
 * and an image-host allow-list. Versioned codec via a version
 * byte on the wire.
 */
@NullMarked
public final class AnnotationStore {

    /** Annotation types. */
    public enum Type {
        TEXT, BOX, LINE, FREEHAND, IMAGE
    }

    /** One annotation. */
    public record Annotation(UUID id, Type type, String data,
            int x, int y, int z, String imageHost) {}

    /** Byte-tagged actions. */
    public static final byte ACTION_CREATE = 1;
    public static final byte ACTION_DELETE = 2;
    public static final byte ACTION_MOVE = 3;
    public static final byte ACTION_CLEAR_ALL = 4;
    public static final byte ACTION_ROTATE = 5;

    public static final int VERSION = 1;

    private final Map<UUID, Annotation> annotations = new HashMap<>();
    private final java.util.Set<String> imageHosts = new java.util.HashSet<>();

    /** Allow an image host. */
    public void allowImageHost(String host) {
        imageHosts.add(host);
    }

    public boolean imageHostAllowed(String host) {
        return imageHosts.contains(host);
    }

    /** Create or replace an annotation; image hosts are allow-listed. */
    public boolean create(Annotation annotation) {
        if (annotation.type() == Type.IMAGE
                && !imageHostAllowed(annotation.imageHost())) {
            return false;
        }
        annotations.put(annotation.id(), annotation);
        return true;
    }

    public boolean delete(UUID id) {
        return annotations.remove(id) != null;
    }

    public void move(UUID id, int x, int y, int z) {
        Annotation existing = annotations.get(id);
        if (existing != null) {
            annotations.put(id, new Annotation(id, existing.type(), existing.data(),
                    x, y, z, existing.imageHost()));
        }
    }

    public void clearAll() {
        annotations.clear();
    }

    /** Rotate an annotation's position around the origin by quarter turns. */
    public void rotate(UUID id, int quarterTurns) {
        Annotation existing = annotations.get(id);
        if (existing == null) {
            return;
        }
        int x = existing.x();
        int z = existing.z();
        int turns = ((quarterTurns % 4) + 4) % 4;
        for (int i = 0; i < turns; i++) {
            int nextX = -z;
            z = x;
            x = nextX;
        }
        annotations.put(id, new Annotation(id, existing.type(), existing.data(),
                x, existing.y(), z, existing.imageHost()));
    }

    public Annotation get(UUID id) {
        return annotations.get(id);
    }

    public int size() {
        return annotations.size();
    }
}
