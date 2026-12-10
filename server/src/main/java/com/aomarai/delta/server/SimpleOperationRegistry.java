package com.aomarai.delta.server;

import com.aomarai.delta.core.OperationRegistry;
import java.util.HashMap;
import java.util.Map;

/**
 * In-memory operation registry (§data model): type id → schema version.
 * The server's single source of truth for which operations exist and at
 * which schema version; admission looks the registered version up before
 * accepting a request (#44).
 *
 * <p>Threading: registration happens once at class init ({@link
 * ServerOperations}); lookups happen on the server thread. No concurrency
 * machinery — a plain {@link HashMap} is enough for a single-writer,
 * main-thread-read table (§hard rule 3: world mutation is server-thread
 * only, and so is every registry touch).
 */
public final class SimpleOperationRegistry implements OperationRegistry {

    private final Map<Integer, Integer> schemaVersionsByTypeId = new HashMap<>();

    @Override
    public void register(int typeId, int schemaVersion) {
        Integer existing = schemaVersionsByTypeId.get(typeId);
        if (existing != null && existing.intValue() != schemaVersion) {
            // §20.1/§hard rule 8: a type id is never reused and a schema
            // version never changes meaning — two different registrations
            // under one id are a wiring bug, not a runtime condition. The
            // original registration survives the rejected one.
            throw new IllegalStateException("operation type id " + typeId
                    + " already registered with schema version " + existing
                    + ", refusing re-registration as " + schemaVersion);
        }
        schemaVersionsByTypeId.put(typeId, schemaVersion);
    }

    @Override
    public boolean isRegistered(int typeId) {
        return schemaVersionsByTypeId.containsKey(typeId);
    }

    /**
     * The registered schema version for a type id, or {@code null} when the
     * id is unknown — admission turns that into {@code E_MALFORMED}
     * (#44), never a guess.
     */
    public Integer schemaVersionOf(int typeId) {
        return schemaVersionsByTypeId.get(typeId);
    }
}
