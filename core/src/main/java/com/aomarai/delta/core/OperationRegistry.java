package com.aomarai.delta.core;

import org.jspecify.annotations.Nullable;

/**
 * Registry of operations (§data model): an operation is (type id, schema
 * version, parameters, selection, seed). The interface tracks which type
 * ids are known at which schema versions, and each registration declares
 * the operation's determinism class (AGENTS L50) — the §6.1 dev-build
 * agreement check consumes it (#109). The richer descriptors (parameter
 * schema, read set, cost estimate, parameter codec) land with the consumers
 * that need them.
 */
public interface OperationRegistry {

    /** Registers an operation descriptor with its determinism class. */
    void register(int typeId, int schemaVersion, Determinism determinism);

    /** True when {@code typeId} is already registered. */
    boolean isRegistered(int typeId);

    /**
     * The determinism class registered for {@code typeId}, or {@code null}
     * when the id is unknown. Callers treat unknown as "no preview
     * contract": the §6.1 agreement check classifies such ops partial
     * (§5.1), never mismatched.
     */
    @Nullable
    Determinism determinismOf(int typeId);
}
