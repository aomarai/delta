package com.aomarai.delta.client.ui.tool;

import com.aomarai.delta.core.BlockDescriptor;
import java.util.Objects;

/**
 * Replace-tool settings (#150/#151, §22.2 P0 replace): the from-mask and
 * the replacement, both palette picks. The wire form is ReplaceParameters
 * (two descriptors, §20.4); the op is non-deterministic — it reads old
 * world state — so the client preview is the §6.5 approximation only.
 */
public record ReplaceSettings(BlockDescriptor from, BlockDescriptor to) {

    public ReplaceSettings {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
    }
}
