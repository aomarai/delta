package com.aomarai.delta.client.ui.tool;

import com.aomarai.delta.core.BlockDescriptor;
import java.util.Objects;

/**
 * Fill-tool settings (#151, §22.2 P0 fill): the target descriptor picked
 * from the block palette. The wire form is a single {@link BlockDescriptor}
 * (FillParameters, §20.4) — weighted palettes are explicitly deferred by
 * the FillParameters javadoc and hard rule 7 forbids reinterpretation, so
 * P0 carries exactly the target and nothing else.
 */
public record FillSettings(BlockDescriptor target) {

    public FillSettings {
        Objects.requireNonNull(target, "target");
    }
}
