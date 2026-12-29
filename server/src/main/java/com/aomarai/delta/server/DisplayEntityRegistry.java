package com.aomarai.delta.server;

import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

/**
 * Display entities and markers (M14, #247): gizmo-driven block,
 * item, and text displays plus interaction-entity manipulation.
 * Spawn/manipulate/delete packets, an item picker, and marker
 * data request/response. Server-side registry; the client draws
 * the gizmo handles.
 */
@NullMarked
public final class DisplayEntityRegistry {

    /** Display entity kinds. */
    public enum Kind {
        BLOCK_DISPLAY,
        ITEM_DISPLAY,
        TEXT_DISPLAY,
        INTERACTION
    }

    /** A display entity. */
    public record DisplayEntity(int id, Kind kind, String payload,
            double x, double y, double z) {}

    private final Map<Integer, DisplayEntity> entities = new HashMap<>();
    private int nextId = 1;

    /** Spawn a display entity; returns its id. */
    public int spawn(Kind kind, String payload, double x, double y, double z) {
        int id = nextId++;
        entities.put(id, new DisplayEntity(id, kind, payload, x, y, z));
        return id;
    }

    /** Manipulate an existing entity (move + payload). */
    public boolean manipulate(int id, String payload, double x, double y, double z) {
        DisplayEntity existing = entities.get(id);
        if (existing == null) {
            return false;
        }
        entities.put(id, new DisplayEntity(id, existing.kind(), payload, x, y, z));
        return true;
    }

    /** Delete an entity. */
    public boolean delete(int id) {
        return entities.remove(id) != null;
    }

    public DisplayEntity get(int id) {
        return entities.get(id);
    }

    public int size() {
        return entities.size();
    }

    /** Marker data request/response: the marker payload at a position. */
    public static String markerData(String markerId, double x, double y, double z) {
        return markerId + "@" + x + "," + y + "," + z;
    }
}
