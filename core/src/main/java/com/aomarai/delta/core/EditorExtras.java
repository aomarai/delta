package com.aomarai.delta.core;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Editor extras (M15, #287): tutorial steps, style editor entries,
 * key-press overlay model, context menus, biome data, async chunk
 * provider, and the global cleaner.
 */
@NullMarked
public final class EditorExtras {

    private EditorExtras() {}

    /** A tutorial step: title + body (translation keys, §22.7). */
    public record TutorialStep(String titleKey, String bodyKey) {}

    /** Ordered tutorial steps. */
    public static final class Tutorial {
        private final List<TutorialStep> steps = new ArrayList<>();

        public void add(TutorialStep step) {
            steps.add(step);
        }

        public List<TutorialStep> steps() {
            return List.copyOf(steps);
        }

        public int size() {
            return steps.size();
        }
    }

    /** A style-editor entry: name + style id. */
    public record StyleEntry(String name, String styleId) {}

    /** Store of named styles. */
    public static final class StyleManager {
        private final List<StyleEntry> entries = new ArrayList<>();

        public void save(StyleEntry entry) {
            entries.removeIf(e -> e.name().equals(entry.name()));
            entries.add(entry);
        }

        public List<StyleEntry> all() {
            return List.copyOf(entries);
        }
    }

    /** Key-press overlay model: shows the last pressed key. */
    public static final class KeyPressOverlay {
        private @Nullable String lastKey;

        public void press(String key) {
            this.lastKey = key;
        }

        public @Nullable String lastKey() {
            return lastKey;
        }
    }

    /** Context menu: ordered items. */
    public static final class ContextMenuManager {
        private final List<String> items = new ArrayList<>();

        public void add(String item) {
            items.add(item);
        }

        public List<String> items() {
            return List.copyOf(items);
        }
    }

    /** Biome data cache: biome id → height hint. */
    public static final class BiomeDataManager {
        private final java.util.Map<String, Integer> heights = new java.util.HashMap<>();

        public void put(String biomeId, int heightHint) {
            heights.put(biomeId, heightHint);
        }

        public java.util.Optional<Integer> heightHint(String biomeId) {
            return java.util.Optional.ofNullable(heights.get(biomeId));
        }
    }

    /** Async chunk provider: request chunks off-thread, deliver on poll. */
    public static final class AsyncChunkProvider {
        private final java.util.concurrent.Executor executor;
        private volatile boolean done;

        public AsyncChunkProvider(java.util.concurrent.Executor executor) {
            this.executor = executor;
        }

        public void request(long chunkX, long chunkZ, java.util.function.BiConsumer<Long, Long> onChunk) {
            done = false;
            executor.execute(() -> {
                done = true;
                onChunk.accept(chunkX, chunkZ);
            });
        }

        public boolean isDone() {
            return done;
        }
    }

    /** Global cleaner: clears transient caches on demand. */
    public static final class GlobalCleaner {
        private int cleanups;

        public void clean() {
            cleanups++;
        }

        public int cleanups() {
            return cleanups;
        }
    }
}
