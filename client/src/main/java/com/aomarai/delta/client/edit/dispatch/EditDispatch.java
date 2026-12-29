package com.aomarai.delta.client.edit.dispatch;

/**
 * The editor's default dispatch chain (M10, #221). Built once per shell
 * session with the two stages that have real behavior today — placement
 * (bound-action dispatch, highest priority) and tool (the active tool's
 * click handling) — and the remaining stages left unregistered until
 * their issues land (selection-modify, selection, clipboard,
 * builder-tools, display-entity, marker, general). Dispatch skips
 * unregistered stages, so behavior is identical to the pre-chain code
 * until each stage is populated.
 */
public final class EditDispatch {

    private final DispatchChain chain = new DispatchChain();

    public EditDispatch(ActionHandler placement, ActionHandler tool) {
        chain.register("placement", placement);
        chain.register("tool", tool);
    }

    /** Dispatch one event; {@code true} if a handler stopped the chain. */
    public boolean dispatch(EditEvent event) {
        return chain.dispatch(event);
    }

    /** Register (or replace) a stage handler — used by M12/M14 issues. */
    public void register(String stage, ActionHandler handler) {
        chain.register(stage, handler);
    }

    public DispatchChain chain() {
        return chain;
    }
}
