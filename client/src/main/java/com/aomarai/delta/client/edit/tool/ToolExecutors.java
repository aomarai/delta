package com.aomarai.delta.client.edit.tool;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;

/**
 * Shared executors for tool work (M10, #227): a named daemon
 * executor for background tool tasks and a work-stealing
 * {@link ForkJoinPool} for parallel region processing. Both are
 * process-wide singletons; tools never create their own threads.
 */
@NullMarked
public final class ToolExecutors {

    private static final ThreadFactory DAEMON_FACTORY = new ThreadFactory() {
        private final AtomicInteger counter = new AtomicInteger(1);

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable,
                    "delta-tool-" + counter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        }
    };

    private static final ExecutorService DAEMON = Executors.newCachedThreadPool(DAEMON_FACTORY);
    private static final ForkJoinPool WORK_POOL = new ForkJoinPool(
            Runtime.getRuntime().availableProcessors());

    private ToolExecutors() {}

    /** Background tool tasks (named daemon threads). */
    public static ExecutorService daemon() {
        return DAEMON;
    }

    /** Work-stealing pool for parallel region processing. */
    public static ForkJoinPool workPool() {
        return WORK_POOL;
    }
}
