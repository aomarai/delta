package com.aomarai.delta.client.ui.layout;

/**
 * Content measurement hook for {@link SizeSpec.Mode#AUTO} nodes: the
 * engine stays pure by asking the caller how big a node's content is on
 * its main axis. The game-facing screen implements this with the MC
 * {@code Font}; headless tests inject a fake. Implementations must be
 * deterministic (same node → same size) so layout golden tests hold.
 */
public interface SizeMeasurer {

    /** Content size of {@code node} along its own main axis, logical px. */
    int mainAxisSize(LayoutNode node);
}
