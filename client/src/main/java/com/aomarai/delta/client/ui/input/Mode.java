package com.aomarai.delta.client.ui.input;

/**
 * The two input modes of §32.15: the viewport captures the mouse for
 * looking and tools; UI mode frees the cursor for panels. Transitions
 * are decided by {@link InputRules} — this enum is just the state.
 */
public enum Mode { VIEWPORT, UI }
