package com.aomarai.delta.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

/**
 * Tinker (M15, #281): in-place block property editing. A
 * {@link TinkerData} holds transformers — rules that map a block state
 * to a neighbour state (e.g. cycling a facing or a level) unless the
 * face is disallowed. {@link #copyProperties(Map, Map)} copies property
 * values from one state descriptor onto another, preserving the target's
 * identity. Pure model: the adapter resolves descriptors to game states.
 */
@NullMarked
public final class Tinker {

    /** One transform rule: state id → next state id, with disallowed faces. */
    public record TinkerBlockTransformer(int stateId, int nextStateId, int[] disallowedFaces) {
        public boolean disallows(int face) {
            for (int f : disallowedFaces) {
                if (f == face) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Registry-derived transformer set; rebuilt when the pack reloads. */
    public static final class TinkerData {
        private final List<TinkerBlockTransformer> transformers = new ArrayList<>();

        public void add(TinkerBlockTransformer transformer) {
            transformers.add(transformer);
        }

        public void clear() {
            transformers.clear();
        }

        /** Next state for {@code stateId} on {@code face}, or -1 when no rule applies. */
        public int transform(int stateId, int face) {
            for (TinkerBlockTransformer transformer : transformers) {
                if (transformer.stateId() == stateId && !transformer.disallows(face)) {
                    return transformer.nextStateId();
                }
            }
            return -1;
        }

        public int size() {
            return transformers.size();
        }
    }

    /** Copy property values from {@code from} onto {@code to} (target identity preserved). */
    public static Map<String, String> copyProperties(Map<String, String> from, Map<String, String> to) {
        var result = new java.util.LinkedHashMap<>(to);
        result.putAll(from);
        return result;
    }
}
