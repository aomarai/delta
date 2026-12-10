package com.aomarai.delta.server;

import com.aomarai.delta.core.FillOperation;

/**
 * The server's operation table (§data model): the one registry instance
 * the admission layer reads and the one place operations register
 * themselves. Fill landed in M1 (#44 wires it into admission); every
 * future operation adds one line to the static initializer.
 */
public final class ServerOperations {

    /** The registry admission consults; never null after class init. */
    public static final SimpleOperationRegistry REGISTRY = new SimpleOperationRegistry();

    static {
        FillOperation.register(REGISTRY);
    }

    private ServerOperations() {}
}
