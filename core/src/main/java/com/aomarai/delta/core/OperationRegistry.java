package com.aomarai.delta.core;

/**
 * Registry of operations (§data model): an operation is (type id, schema
 * version, parameters, selection, seed). Each op declares its parameter
 * schema, read set, determinism, cost estimate and parameter codec.
 */
public interface OperationRegistry {

    /** Registers an operation descriptor identified by type id and schema version. */
    void register(int typeId, int schemaVersion);

    /** True when {@code typeId} is already registered. */
    boolean isRegistered(int typeId);
}
