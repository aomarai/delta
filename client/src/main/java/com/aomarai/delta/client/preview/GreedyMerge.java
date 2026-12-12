package com.aomarai.delta.client.preview;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * §5.2 Level 2 meshing: greedy face merge — collapse runs of coplanar
 * adjacent ghost faces into single quads, the classic two-pass greedy
 * sweep (row spans along one tangent axis, then merge equal adjacent
 * spans along the other). Deterministic: grouping preserves input
 * encounter order (from {@link GhostDiff}'s canonical order) and merges
 * use stable sorts, so equal input always yields equal output.
 *
 * <p>Input order does not need to be sorted — each (direction, plane,
 * line) group is sorted by its along coordinate before run merging. Two
 * passes: pass 1 merges collinear runs into spans; pass 2 merges spans
 * that share along-range and are adjacent along the line axis. An
 * L-shaped region yields two quads, never one over-merged rectangle.</p>
 *
 * <p>Event-driven input (§5.2 step 5), not per-frame — allocation here
 * stays outside the per-frame rule (AGENTS L74).</p>
 */
public final class GreedyMerge {

    private GreedyMerge() {}

    /**
     * Greedy-merged quads for the face list. Faces on different planes,
     * directions, or non-adjacent coordinates never combine.
     */
    public static List<GhostQuad> merge(List<GhostFace> faces) {
        // Pass 1: group by (direction, plane coordinate, line coordinate),
        // then merge contiguous along-runs into spans.
        Map<GroupKey, List<Long>> groups = new LinkedHashMap<>();
        for (GhostFace face : faces) {
            GhostDirection dir = face.direction();
            GroupKey key = new GroupKey(dir,
                    dir.planeCoordinate(face.x(), face.y(), face.z()),
                    dir.lineCoordinate(face.x(), face.y(), face.z()));
            groups.computeIfAbsent(key, k -> new ArrayList<>())
                    .add(dir.alongCoordinate(face.x(), face.y(), face.z()));
        }
        List<Span> spans = new ArrayList<>();
        for (Map.Entry<GroupKey, List<Long>> entry : groups.entrySet()) {
            GroupKey key = entry.getKey();
            long[] along = entry.getValue().stream().mapToLong(Long::longValue).sorted().toArray();
            int i = 0;
            while (i < along.length) {
                int runEnd = i + 1;
                while (runEnd < along.length && along[runEnd] == along[runEnd - 1] + 1) {
                    runEnd++;
                }
                spans.add(new Span(key.dir(), key.plane(), key.line(),
                        along[i], runEnd - i));
                i = runEnd;
            }
        }
        // Pass 2: group spans by (direction, plane, along-start, width) and
        // merge contiguous line-runs into final quads.
        Map<SpanKey, List<Long>> spanGroups = new LinkedHashMap<>();
        for (Span span : spans) {
            SpanKey key = new SpanKey(span.dir(), span.plane(),
                    span.along(), span.len());
            spanGroups.computeIfAbsent(key, k -> new ArrayList<>())
                    .add(span.line());
        }
        List<GhostQuad> quads = new ArrayList<>();
        for (Map.Entry<SpanKey, List<Long>> entry : spanGroups.entrySet()) {
            SpanKey key = entry.getKey();
            long[] lines = entry.getValue().stream().mapToLong(Long::longValue).sorted().toArray();
            int i = 0;
            while (i < lines.length) {
                int runEnd = i + 1;
                while (runEnd < lines.length && lines[runEnd] == lines[runEnd - 1] + 1) {
                    runEnd++;
                }
                quads.add(toQuad(key, lines[i], runEnd - i));
                i = runEnd;
            }
        }
        return quads;
    }

    /** Rebuilds the 3D anchor from the group keys and merged extents. */
    private static GhostQuad toQuad(SpanKey key, long lineStart, int height) {
        GhostDirection dir = key.dir();
        long x;
        long y;
        long z;
        if (dir == GhostDirection.NORTH || dir == GhostDirection.SOUTH) {
            // U = +X (along), V = +Y (line), plane = z.
            x = key.along();
            y = lineStart;
            z = key.plane();
        } else if (dir == GhostDirection.WEST || dir == GhostDirection.EAST) {
            // U = +Z (along), V = +Y (line), plane = x.
            x = key.plane();
            y = lineStart;
            z = key.along();
        } else {
            // UP/DOWN: U = +X (along), V = +Z (line), plane = y.
            x = key.along();
            y = key.plane();
            z = lineStart;
        }
        return new GhostQuad(x, y, z, dir, key.width(), height);
    }

    private record GroupKey(GhostDirection dir, long plane, long line) {
    }

    private record Span(GhostDirection dir, long plane, long line,
            long along, int len) {
    }

    private record SpanKey(GhostDirection dir, long plane, long along, int width) {
    }
}
