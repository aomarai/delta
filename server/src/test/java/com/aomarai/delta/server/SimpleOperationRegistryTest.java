package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.Determinism;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.ReplaceOperation;
import org.junit.jupiter.api.Test;

/**
 * Registry semantics (#44): lookup by type id, the fail-fast on conflicting
 * re-registration (§20.1: a type id is never reused), and the M1 wiring —
 * {@link ServerOperations} registers fill at class init.
 */
class SimpleOperationRegistryTest {

    @Test
    void registersAndLooksUpSchemaVersions() {
        SimpleOperationRegistry registry = new SimpleOperationRegistry();
        assertFalse(registry.isRegistered(42));
        registry.register(42, 7, Determinism.DETERMINISTIC);
        assertTrue(registry.isRegistered(42));
        assertEquals(Integer.valueOf(7), registry.schemaVersionOf(42));
        assertEquals(null, registry.schemaVersionOf(43), "unknown ids are null, not 0");
    }

    @Test
    void conflictingReRegistrationFailsFast() {
        SimpleOperationRegistry registry = new SimpleOperationRegistry();
        registry.register(42, 7, Determinism.DETERMINISTIC);
        assertThrows(IllegalStateException.class,
                () -> registry.register(42, 8, Determinism.DETERMINISTIC),
                "a type id is never reused with a different schema (§20.1)");
        // The original registration survives the rejected one.
        assertEquals(Integer.valueOf(7), registry.schemaVersionOf(42));
    }

    @Test
    void idempotentReRegistrationIsAllowed() {
        SimpleOperationRegistry registry = new SimpleOperationRegistry();
        registry.register(42, 7, Determinism.DETERMINISTIC);
        registry.register(42, 7, Determinism.DETERMINISTIC);
        assertEquals(Integer.valueOf(7), registry.schemaVersionOf(42));
    }

    @Test
    void determinismIsRegisteredAndQueried() {
        // #109: the determinism class is part of every registration —
        // the §6.1 agreement check looks it up by type id.
        SimpleOperationRegistry registry = new SimpleOperationRegistry();
        registry.register(42, 7, Determinism.DETERMINISTIC);
        registry.register(43, 1, Determinism.NON_DETERMINISTIC);
        assertEquals(Determinism.DETERMINISTIC, registry.determinismOf(42));
        assertEquals(Determinism.NON_DETERMINISTIC, registry.determinismOf(43));
        assertEquals(null, registry.determinismOf(44), "unknown ids are null, not a class");
    }

    @Test
    void conflictingDeterminismReRegistrationFailsFast() {
        SimpleOperationRegistry registry = new SimpleOperationRegistry();
        registry.register(42, 7, Determinism.DETERMINISTIC);
        assertThrows(IllegalStateException.class,
                () -> registry.register(42, 7, Determinism.NON_DETERMINISTIC),
                "the determinism class never changes meaning under one id (§6 :693)");
        assertEquals(Determinism.DETERMINISTIC, registry.determinismOf(42));
    }

    @Test
    void serverOperationsRegistersFill() {
        // Class-init wiring: fill is the one operation M1 ships (#44).
        assertEquals(Integer.valueOf(FillOperation.SCHEMA_VERSION),
                ServerOperations.REGISTRY.schemaVersionOf(FillOperation.TYPE_ID));
        assertTrue(ServerOperations.REGISTRY.isRegistered(FillOperation.TYPE_ID));
        // #109: fill's determinism flag — the §6.1 agreement check's
        // marking path input (§21.9: golden-hash stable).
        assertEquals(Determinism.DETERMINISTIC,
                ServerOperations.REGISTRY.determinismOf(FillOperation.TYPE_ID));
    }

    @Test
    void serverOperationsRegistersReplace() {
        // Class-init wiring: replace (#150) joins fill through the same
        // one line of ServerOperations.
        assertEquals(Integer.valueOf(ReplaceOperation.SCHEMA_VERSION),
                ServerOperations.REGISTRY.schemaVersionOf(ReplaceOperation.TYPE_ID));
        assertTrue(ServerOperations.REGISTRY.isRegistered(ReplaceOperation.TYPE_ID));
        // #150: replace's patch depends on old world state read through
        // the caller's reader (§6:693 "depends on world state") —
        // NON_DETERMINISTIC: the §6.1 agreement check consumes this and
        // never compares (§6.5 preview is approximation only).
        assertEquals(Determinism.NON_DETERMINISTIC,
                ServerOperations.REGISTRY.determinismOf(ReplaceOperation.TYPE_ID));
    }

    @Test
    void toolKeyMapsEveryOpAndRejectsUnknown() {
        // The admission layer resolves tool facts through these keys
        // (§19.4 nodes); every registered op has exactly one line.
        assertEquals(EditorNodes.TOOL_FILL,
                ServerOperations.toolKeyOf(FillOperation.TYPE_ID));
        assertEquals(EditorNodes.TOOL_REPLACE,
                ServerOperations.toolKeyOf(ReplaceOperation.TYPE_ID));
        // Unknown ids never reach a gate — admission refuses them as
        // malformed first (§22.6 check order).
        assertNull(ServerOperations.toolKeyOf(0x0000DEAD));
    }
}
