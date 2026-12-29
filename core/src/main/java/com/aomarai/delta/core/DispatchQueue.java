package com.aomarai.delta.core;

import java.util.ArrayDeque;
import org.jspecify.annotations.NullMarked;

/**
 * Credit-budgeted dispatch queue (the apply-path dispatcher, #279):
 * tasks are queued and run only while {@code availableDispatchSends}
 * credits remain; the server pushes credits via
 * {@link #updateAvailableDispatchSends(int, int)} (default 1024/sec,
 * capped at the server's maximum). When credits run out, dispatching
 * pauses for {@link #EXHAUSTED_DELAY_TICKS} ticks before resuming —
 * the observed throttle that keeps a large edit from flooding the
 * connection. Pure model: the client adapter drives {@link #tick()} on
 * the client tick; the server enforces the same budget on its side.
 */
@NullMarked
public final class DispatchQueue {

    /** Pause length when the credit budget is exhausted (observed: 20 ticks). */
    public static final int EXHAUSTED_DELAY_TICKS = 20;

    /** Default dispatch rate (origin: observed 1024 sends/sec default). */
    public static final int DEFAULT_RATE_PER_SECOND = 1024;

    /** A unit of dispatch work: sends up to {@code maxSendable} chunks per tick. */
    public interface DispatchTask {
        /** Send up to {@code maxSendable} chunks; returns how many were sent. */
        int tick(int maxSendable);

        boolean isDone();
    }

    private final ArrayDeque<DispatchTask> tasks = new ArrayDeque<>();
    private int availableDispatchSends = 0;
    private int delayDueToExhaustedDispatchSends = 0;

    /** Queue a task and attempt to run it immediately. */
    public void addTask(DispatchTask task) {
        tasks.addLast(task);
        runTasks();
    }

    /** Server push: add credits, clamped to {@code max}. */
    public void updateAvailableDispatchSends(int add, int max) {
        availableDispatchSends = (int) Math.min((long) availableDispatchSends + add, (long) max);
    }

    /** True when credits are exhausted or the pause is still running. */
    public boolean exhaustedDispatchSends() {
        return availableDispatchSends <= 0 || delayDueToExhaustedDispatchSends > 0;
    }

    /** One client tick: decay the pause, then run queued tasks. */
    public void tick() {
        if (delayDueToExhaustedDispatchSends > 0) {
            delayDueToExhaustedDispatchSends--;
        } else {
            runTasks();
        }
    }

    private void runTasks() {
        if (availableDispatchSends <= 0 || tasks.isEmpty()) {
            return;
        }
        delayDueToExhaustedDispatchSends = 0;
        while (!tasks.isEmpty() && availableDispatchSends > 0) {
            DispatchTask task = tasks.peekFirst();
            int sent = task.tick(availableDispatchSends);
            availableDispatchSends -= sent;
            if (!task.isDone()) {
                break;
            }
            tasks.removeFirst();
        }
        if (availableDispatchSends <= 0) {
            delayDueToExhaustedDispatchSends = EXHAUSTED_DELAY_TICKS;
        }
    }

    public int availableDispatchSends() {
        return availableDispatchSends;
    }

    public int pendingTasks() {
        return tasks.size();
    }
}
