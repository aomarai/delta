package com.aomarai.delta.client.edit.dispatch;

/**
 * One stage of the dispatch chain. Handlers are pure routing decisions:
 * they inspect the {@link EditEvent} and return an {@link ActionResult}.
 * A handler must not call {@link DispatchChain#dispatch} directly — the
 * chain owns iteration, and re-entry is guarded.
 */
@FunctionalInterface
public interface ActionHandler {

    /** Handle one event; never mutate the event. */
    ActionResult handle(EditEvent event);
}
