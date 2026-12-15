package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.Selection;
import java.util.function.BooleanSupplier;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The registry and composition behind the protection seam (#145, §19.4
 * per-world pluggability, §23.2 claim-adapter SPI): per-dimension
 * registration, any-true composition with short-circuit, cache
 * invalidation on registration, and the default ALLOW_ALL regression
 * (gate off + no registrations → false).
 *
 * <p>The spawn-enablement seam is pinned per test (restored after) so no
 * unit test reads {@code DeltaConfig} — the repo convention. The
 * MC-facing spawn path (dedicated gate, respawn dimension, radius) is
 * proven by the E2E protection leg. Each test uses its own dimension
 * identifier: the registry is static and JVM-global.
 */
class DeltaClaimsTest {

    private final BooleanSupplier originalSpawnEnabled = DeltaClaims.spawnEnabled;

    @AfterEach
    void restoreSpawnSeam() {
        DeltaClaims.spawnEnabled = originalSpawnEnabled;
    }

    /** A claim adapter recording its calls, answering a fixed value. */
    private static final class FakeClaim implements ProtectionProvider {

        private final boolean answer;
        private int calls;
        private Selection lastSelection;
        private ServerPlayer lastPlayer;
        private ServerLevel lastLevel;

        FakeClaim(boolean answer) {
            this.answer = answer;
        }

        @Override
        public boolean isRegionProtected(ServerPlayer player, ServerLevel level,
                Selection selection) {
            calls++;
            lastPlayer = player;
            lastLevel = level;
            lastSelection = selection;
            return answer;
        }
    }

    private static Identifier dim(String name) {
        return Identifier.fromNamespaceAndPath("delta-test", name);
    }

    @Test
    void defaultCompositionAnswersAllowAll() {
        DeltaClaims.spawnEnabled = () -> false;
        ProtectionProvider provider = DeltaClaims.compose(dim("allow-all"));
        Selection selection = Selection.box(0, 0, 0, 1, 1, 1);
        // The #145 regression bar: gate off + no registrations = the
        // pre-#145 behavior (nothing protected).
        assertFalse(provider.isRegionProtected(null, null, selection));
        // Side-effect-free repeated calls answer consistently (seam contract).
        assertFalse(provider.isRegionProtected(null, null, selection));
    }

    @Test
    void registeredClaimProtectsAndReceivesTheCall() {
        DeltaClaims.spawnEnabled = () -> false;
        Identifier key = dim("registered");
        FakeClaim claim = new FakeClaim(true);
        DeltaClaims.register(key, claim);
        Selection selection = Selection.box(-5, -5, -5, 5, 5, 5);
        ProtectionProvider provider = DeltaClaims.compose(key);
        assertTrue(provider.isRegionProtected(null, null, selection));
        assertEquals(1, claim.calls);
        // The selection rides through the composition untouched (identity).
        assertSame(selection, claim.lastSelection);
    }

    @Test
    void chainCompletesWhenAllClaimsAreFalse() {
        DeltaClaims.spawnEnabled = () -> false;
        Identifier key = dim("all-false");
        FakeClaim first = new FakeClaim(false);
        FakeClaim second = new FakeClaim(false);
        DeltaClaims.register(key, first);
        DeltaClaims.register(key, second);
        ProtectionProvider provider = DeltaClaims.compose(key);
        assertFalse(provider.isRegionProtected(null, null, Selection.box(0, 0, 0, 1, 1, 1)));
        assertEquals(1, first.calls);
        assertEquals(1, second.calls);
    }

    @Test
    void firstTrueShortCircuitsTheChain() {
        DeltaClaims.spawnEnabled = () -> false;
        Identifier key = dim("short-circuit");
        FakeClaim first = new FakeClaim(true);
        FakeClaim second = new FakeClaim(false);
        DeltaClaims.register(key, first);
        DeltaClaims.register(key, second);
        ProtectionProvider provider = DeltaClaims.compose(key);
        assertTrue(provider.isRegionProtected(null, null, Selection.box(0, 0, 0, 1, 1, 1)));
        assertEquals(1, first.calls);
        // The second adapter never ran — registration order is respected.
        assertEquals(0, second.calls);
    }

    @Test
    void registerInvalidatesTheComposedCache() {
        DeltaClaims.spawnEnabled = () -> false;
        Identifier key = dim("invalidation");
        DeltaClaims.COMPOSED.put(key, ProtectionProvider.ALLOW_ALL);
        DeltaClaims.register(key, new FakeClaim(true));
        // A registration must drop the cached composition so the next
        // providerFor rebuilds with the new adapter.
        assertNull(DeltaClaims.COMPOSED.get(key));
        // And the fresh composition sees the registered adapter.
        assertTrue(DeltaClaims.compose(key)
                .isRegionProtected(null, null, Selection.box(0, 0, 0, 1, 1, 1)));
    }
}
