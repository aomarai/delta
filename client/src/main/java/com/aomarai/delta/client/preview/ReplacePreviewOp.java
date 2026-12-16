package com.aomarai.delta.client.preview;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.OldStateReader;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.ReplaceOperation;
import com.aomarai.delta.core.Selection;
import java.util.Objects;

/**
 * The replace adapter over the {@link PreviewOp} seam (#151, #150):
 * replace is non-deterministic — the patch depends on old world state
 * read through the caller's {@link OldStateReader} (§21.3). The overlay
 * passes a {@link ClientOldStateReader} over the client world; unloaded
 * sections carry air descriptors, and an air descriptor never matches a
 * non-air from-mask, so unloaded regions contribute nothing rather than
 * garbage (§5.3 unknown-vs-real discipline).
 */
public record ReplacePreviewOp(ReplaceOperation operation) implements PreviewOp {

    public ReplacePreviewOp {
        Objects.requireNonNull(operation, "operation");
    }

    @Override
    public Selection selection() {
        return operation.selection();
    }

    @Override
    public Kind kind() {
        return Kind.CHANGE;
    }

    @Override
    public BlockDescriptor previewTarget() {
        return operation.to();
    }

    @Override
    public Patch toPatch(OldStateReader oldStates) {
        return operation.toPatch(oldStates);
    }
}
