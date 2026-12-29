package com.aomarai.delta.server;

import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

/**
 * World properties (M13, #243): server-persisted per-block
 * properties with a register/set/ack protocol. A property is
 * registered once (name + type), then set per position; the ack
 * confirms the server applied it.
 */
@NullMarked
public final class WorldProperties {

    /** Property types. */
    public enum PropertyType {
        INT, STRING, BOOL
    }

    private final Map<String, PropertyType> registered = new HashMap<>();
    private final Map<Long, Map<String, Object>> values = new HashMap<>();

    /** Register a property; false when already registered. */
    public boolean register(String name, PropertyType type) {
        return registered.putIfAbsent(name, type) == null;
    }

    /** Set a property at a position; false when unregistered. */
    public boolean set(int x, int y, int z, String name, Object value) {
        if (!registered.containsKey(name)) {
            return false;
        }
        long key = com.aomarai.delta.core.PositionPack.pack(x, y, z);
        values.computeIfAbsent(key, k -> new HashMap<>()).put(name, value);
        return true;
    }

    /** The property value at a position, or null. */
    public Object get(int x, int y, int z, String name) {
        Map<String, Object> at = values.get(
                com.aomarai.delta.core.PositionPack.pack(x, y, z));
        return at == null ? null : at.get(name);
    }

    public boolean isRegistered(String name) {
        return registered.containsKey(name);
    }
}
