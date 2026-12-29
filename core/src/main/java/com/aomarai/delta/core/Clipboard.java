package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * The clipboard holder (M15, #280): current object plus a monotonic id.
 * Every {@link #setClipboard} increments the id — previews and paste
 * previews capture the id at creation and are invalidated when it
 * changes.
 */
@NullMarked
public final class Clipboard {

    private @Nullable ClipboardObject current;
    private long id = 0;

    public void setClipboard(ClipboardObject object) {
        current = object;
        id++;
    }

    public @Nullable ClipboardObject current() {
        return current;
    }

    public long id() {
        return id;
    }

    public void clear() {
        current = null;
        id++;
    }
}
