package com.aomarai.delta.server;

import com.aomarai.delta.core.Capabilities;
import com.aomarai.delta.core.ErrorCode;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;

/**
 * Server-side enforcement for admission-gated capabilities (M15, #281):
 * INFINITE_REACH and PHANTOM are never granted by a client claim alone —
 * the server re-checks the operator tier before honoring them. NO_CLIP
 * is enforced by the movement-bypass mixin (#286); this enforcer covers
 * the admission-gated set.
 */
@NullMarked
public final class CapabilityEnforcer {

    private CapabilityEnforcer() {}

    /**
     * Reject when {@code capabilities} enables an admission-gated toggle
     * without the admin tier. Empty when the request may proceed.
     */
    public static Optional<OpAdmission.Rejection> check(Capabilities capabilities,
            OpAdmission.PlayerFacts player, OpAdmission.PermissionSettings policy) {
        int[] gated = {Capabilities.INFINITE_REACH, Capabilities.PHANTOM};
        for (int capability : gated) {
            if (capabilities.has(capability) && !OpAdmission.hasAdminTier(player, policy)) {
                return Optional.of(new OpAdmission.Rejection(ErrorCode.E_NOT_PERMITTED));
            }
        }
        return Optional.empty();
    }
}
