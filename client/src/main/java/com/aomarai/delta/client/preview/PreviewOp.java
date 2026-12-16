package com.aomarai.delta.client.preview;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.OldStateReader;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.Selection;

/**
 * The previewable operation seam (#151, §5.1/§6.5): what
 * {@link PreviewSession} holds and {@code PreviewOverlay.recompute}
 * renders, generalized beyond fill so replace previews through the same
 * pipeline (nightly baselines, mesh budgeting, §5.3 unknown-region
 * marking). The ADAPTERS translate core ops into this interface — the
 * overlay never branches on concrete op classes.
 *
 * <p>{@code kind} picks the ghost tint at recompute (§26.2; #151 CVD
 * rule: distinct hue AND luminance, pattern mode stays the non-color
 * mechanism, #142). {@code previewTarget} is the state the counts and
 * the diff compare against — fill's target, replace's replacement.
 *
 * <p>{@code toPatch}'s reader is required for {@link Kind#CHANGE}
 * (replace reads old states, §21.3) and unused for {@link Kind#ADD}
 * (fill never reads the world) — recompute passes {@code null} for ADD.
 * A removal preview (air target) emits no faces (the #106 deferral):
 * outline + counts + status carry it, the tint is moot.
 */
public interface PreviewOp {

    /** What the preview draws: fill (add) or replace (change). */
    enum Kind { ADD, CHANGE }

    /** The bounding selection (§20.2 wire value). */
    Selection selection();

    /** Tint-selecting kind (§26.2). */
    Kind kind();

    /** The descriptor counts/diff compare against. */
    BlockDescriptor previewTarget();

    /** The patch the preview renders (§6.5 client-side approximation). */
    Patch toPatch(OldStateReader oldStates);
}
