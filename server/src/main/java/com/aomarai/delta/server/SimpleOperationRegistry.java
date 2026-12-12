package com.aomarai.delta.server;

import com.aomarai.delta.core.Determinism;
import com.aomarai.delta.core.OperationRegistry;
import java.util.HashMap;
import java.util.Map;

/**
 * In-memory operation registry (§data model): type id → (schema version,
 * determinism class). The server's single source of truth for which
 * operations exist, at which schema version, and whether their preview is
 * an exact contract or an approximation (#109); admission looks the
 * registered version up before accepting a request (#44), and the §6.1
 * agreement check looks the determinism class up (#109).
 *
 * <p>Threading: registration happens once at class init ({@link
 * ServerOperations}); lookups happen on the server thread. No concurrency
 * machinery — a plain {@link HashMap} is enough for a single-writer,
 * main-thread-read table (§hard rule 3: world mutation is server-thread
 * only, and so is every registry touch).
 */
public final class SimpleOperationRegistry implements OperationRegistry {

    /** One registration: the schema version and the determinism class. */
    private record Registration(int schemaVersion, Determinism determinism) {}

    private final Map<Integer, Registration> registrationsByTypeId = new HashMap<>();

    @Override
    public void register(int typeId, int schemaVersion, Determinism determinism) {
        Registration existing = registrationsByTypeId.get(typeId);
        if (existing != null
                && (existing.schemaVersion() != schemaVersion
                        || existing.determinism() != determinism)) {
            // §20.1/§hard rule 8: a type id is never reused and a schema
            // version never changes meaning — two different registrations
            // under one id are a wiring bug, not a runtime condition. The
            // original registration survives the rejected one. The
            // determinism class follows the same rule (§6 :693: a marked
            // op stays marked).
            throw new IllegalStateException("operation type id " + typeId
                    + " already registered with schema version " + existing.schemaVersion()
                    + " / determinism " + existing.determinism()
                    + ", refusing re-registration as " + schemaVersion + " / " + determinism);
        }
        registrationsByTypeId.put(typeId, new Registration(schemaVersion, determinism));
    }

    @Override
    public boolean isRegistered(int typeId) {
        return registrationsByTypeId.containsKey(typeId);
    }

    /**
     * The registered schema version for a type id, or {@code null} when the
     * id is unknown — admission turns that into {@code E_MALFORMED}
     * (#44), never a guess.
     */
    public Integer schemaVersionOf(int typeId) {
        Registration registration = registrationsByTypeId.get(typeId);
        return registration == null ? null : registration.schemaVersion();
    }

    /**
     * The registered determinism class for a type id, or {@code null} when
     * the id is unknown — the agreement check turns that into a partial
     * classification (§5.1), never a mismatch (#109).
     */
    @Override
    public Determinism determinismOf(int typeId) {
        Registration registration = registrationsByTypeId.get(typeId);
        return registration == null ? null : registration.determinism();
    }
}
