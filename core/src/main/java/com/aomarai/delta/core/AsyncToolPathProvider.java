package com.aomarai.delta.core;

import java.util.concurrent.Executor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Async path provider (M15, #284): submits path computation to an
 * executor and hands finished buffers to the caller via a callback on
 * the calling thread's next tick — never mutating the world off-thread.
 * The provider is the seam between the synchronous {@link ToolPather}
 * backends and the render thread.
 */
@NullMarked
public final class AsyncToolPathProvider {

    /** Callback receiving a finished path. */
    public interface PathCallback {
        void onPath(long[][] path);
    }

    private final Executor executor;
    private volatile long @Nullable [][] pending;
    private volatile boolean done;

    public AsyncToolPathProvider(Executor executor) {
        this.executor = executor;
    }

    /** Submit a computation; the result is delivered by {@link #poll}. */
    public void submit(ToolPather pather, ToolPather.PathSnapshot snapshot) {
        done = false;
        pending = null;
        executor.execute(() -> {
            pending = pather.compute(snapshot);
            done = true;
        });
    }

    /** Deliver the finished path if ready (call on the render thread). */
    public boolean poll(PathCallback callback) {
        if (!done || pending == null) {
            return false;
        }
        long[][] path = pending;
        pending = null;
        done = false;
        callback.onPath(path);
        return true;
    }

    public boolean isDone() {
        return done;
    }
}
