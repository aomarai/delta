package com.aomarai.delta.client.preview;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.OldStateReader;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.Selection;
import java.util.Objects;

/**
 * The fill adapter over the {@link PreviewOp} seam (#151): fill reads no
 * old state (§21.3 — deterministic), so {@link #toPatch} ignores the
 * reader the overlay passes (null by contract).
 */
public record FillPreviewOp(FillOperation operation) implements PreviewOp {

    public FillPreviewOp {
        Objects.requireNonNull(operation, "operation");
    }

    @Override
    public Selection selection() {
        return operation.selection();
    }

    @Override
    public Kind kind() {
        return Kind.ADD;
    }

    @Override
    public BlockDescriptor previewTarget() {
        return operation.target();
    }

    @Override
    public Patch toPatch(OldStateReader oldStates) {
        return operation.toPatch();
    }
}
