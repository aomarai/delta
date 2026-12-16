package com.aomarai.delta.server;

import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.ReplaceOperation;

/**
 * The server's operation table (§data model): the one registry instance
 * the admission layer reads and the one place operations register
 * themselves. Fill landed in M1 (#44 wires it into admission); replace
 * (#150) follows the same one-line pattern; every future operation adds
 * one line to the static initializer.
 */
public final class ServerOperations {

    /** The registry admission consults; never null after class init. */
    public static final SimpleOperationRegistry REGISTRY = new SimpleOperationRegistry();

    static {
        FillOperation.register(REGISTRY);
        ReplaceOperation.register(REGISTRY); // #150
    }

    /**
     * The editor tool key (§19.5 command table; §19.4 {@code
     * editor.tool.<key>} nodes) an operation type id exercises, or null
     * when the op is not tool-gated (#144). The ONE mapping both channels
     * resolve tool facts through; unknown ids never reach a gate —
     * admission refuses them as malformed first (§22.6 check order).
     * Every op adds one line here (#144's machinery is generic).
     */
    public static String toolKeyOf(int typeId) {
        if (typeId == FillOperation.TYPE_ID) {
            return EditorNodes.TOOL_FILL;
        }
        if (typeId == ReplaceOperation.TYPE_ID) {
            return EditorNodes.TOOL_REPLACE; // #150
        }
        return null;
    }

    private ServerOperations() {}
}
