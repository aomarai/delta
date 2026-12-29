package com.aomarai.delta.core;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

/**
 * A clipboard object (M15, #280): either an {@link Anonymous} copy of a
 * region (chunked blocks, block entities, entities, name, preferred yaw,
 * containsAir) or a {@link FromBlueprint} reference that requires the
 * {@code CAN_IMPORT_BLOCKS} permission to paste. The {@link Clipboard}
 * holder increments a monotonic id on every {@code setClipboard} so
 * consumers can detect staleness.
 */
@NullMarked
public sealed interface ClipboardObject permits ClipboardObject.Anonymous, ClipboardObject.FromBlueprint {

    /** Anonymous region copy. */
    record Anonymous(ChunkedBlockRegion region, Map<Long, CompressedBlockEntity> blockEntities,
            List<String> entities, String name, float preferredYaw, boolean containsAir)
            implements ClipboardObject {}

    /** Blueprint reference; gated by {@code CAN_IMPORT_BLOCKS}. */
    record FromBlueprint(String blueprintId, byte[] encoded) implements ClipboardObject {}

    /** Permission node gating {@link FromBlueprint} pastes. */
    String PERMISSION_IMPORT_BLOCKS = "editor.clipboard.import";
}
