package com.aomarai.delta.client.edit.dispatch;

/**
 * The result of a dispatch-chain handler for one {@link EditEvent}:
 *
 * <ul>
 *   <li>{@link #USED_STOP} — the event was consumed; no later handler runs.</li>
 *   <li>{@link #USED_CONT} — the handler acted but later handlers may also act.</li>
 *   <li>{@link #NOT_HANDLED} — the handler did nothing; fall through.</li>
 * </ul>
 *
 * <p>Stage order is fixed (selection-modify → placement → tool → selection →
 * clipboard → builder tools → display-entity → marker → general → fallback).
 */
public enum ActionResult {
    USED_STOP,
    USED_CONT,
    NOT_HANDLED
}
