package com.aomarai.delta.core;

/**
 * Registry of operations (§data model): an operation is (type id, schema
 * version, parameters, selection, seed). The interface tracks which type
 * ids are known at which schema versions; the richer descriptors (parameter
 * schema, read set, determinism, cost estimate, parameter codec) land with
 * the consumers that need them.
 */
public interface OperationRegistry {

    /** Registers an operation descriptor identified by type id and schema version. */
    void register(int typeId, int schemaVersion);

    /** True when {@code typeId} is already registered. */
    boolean isRegistered(int typeId);
}
