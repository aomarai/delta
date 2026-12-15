package com.aomarai.delta.server;

import com.aomarai.delta.DeltaConfig;
import com.aomarai.delta.core.Selection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * The region-protection registry (#145; §23.2 :2328-2330 "a small
 * interface for answering 'may this player edit this region?'" — the
 * interface IS {@link ProtectionProvider}, already public: reusing it
 * avoids a second interface with inverted semantics; §19.4 per-world
 * pluggability, #47).
 *
 * <p>The three protection categories resolve here:
 * <ul>
 *   <li><b>protected spawn</b> — the built-in {@link SpawnProtectionAdapter},
 *       gated at use time by {@code protection.spawn_enabled} (default
 *       off: ALLOW_ALL semantics until an admin enables it).</li>
 *   <li><b>mod claims</b> — claim mods register a
 *       {@link ProtectionProvider} per dimension identifier; any adapter
 *       answering true protects the selection.</li>
 *   <li><b>fake-player regions</b> — no vanilla/NeoForge API models claims
 *       held by fake players (investigated for #145 against 1.21.11 /
 *       NeoForge 21.11.48: nothing in the surface). This SPI IS the
 *       mechanism for that category: a claim system that materializes
 *       claims via fake players registers here and answers from its own
 *       state.</li>
 * </ul>
 *
 * <p>Registration is expected from mod constructors (mod bus), before the
 * first admission request; the maps are not concurrent. The composed
 * provider per dimension is cached — zero per-request allocation (L74) —
 * and invalidated on registration. The composed chain is side-effect free
 * and answers consistently on repeated calls (the {@link ProtectionProvider}
 * seam contract); source-naming for the audit trail is deferred with the
 * boolean seam (§22.6 "if available": the typed code is what the audit
 * carries today).
 */
public final class DeltaClaims {

    /** Built-in adapter, evaluated after the registered claim adapters. */
    private static final SpawnProtectionAdapter SPAWN = new SpawnProtectionAdapter();

    /**
     * Spawn-enablement seam — read at use time (#47: a config edit takes
     * effect on the next request). Package-private so unit tests can pin
     * it without loading {@link DeltaConfig} (repo convention: unit tests
     * never read config — they inject the seam).
     */
    static volatile BooleanSupplier spawnEnabled =
            () -> DeltaConfig.PROTECTION_SPAWN_ENABLED.get();

    /** Registered claim adapters per dimension identifier, in registration order. */
    private static final Map<Identifier, List<ProtectionProvider>> REGISTERED = new HashMap<>();

    /**
     * Composed providers per dimension, invalidated on registration.
     * Package-private: the invalidation test seam.
     */
    static final Map<Identifier, ProtectionProvider> COMPOSED = new HashMap<>();

    private DeltaClaims() {}

    /**
     * Registers a claim adapter for a dimension
     * ({@code level.dimension().identifier()} — e.g. {@code minecraft:overworld}).
     * Call during mod construction. Re-registering appends: every adapter
     * is evaluated and any true answer protects the selection.
     */
    public static void register(Identifier dimension, ProtectionProvider provider) {
        REGISTERED.computeIfAbsent(dimension, k -> new ArrayList<>()).add(provider);
        COMPOSED.remove(dimension);
    }

    /**
     * The composed provider for a level: its registered claim adapters,
     * then the built-in spawn adapter behind the use-time config gate.
     */
    public static ProtectionProvider providerFor(ServerLevel level) {
        Identifier key = level.dimension().identifier();
        ProtectionProvider composed = COMPOSED.get(key);
        if (composed == null) {
            composed = compose(key);
            COMPOSED.put(key, composed);
        }
        return composed;
    }

    /** Builds a composed provider — package-private: the unit-test seam. */
    static ProtectionProvider compose(Identifier key) {
        List<ProtectionProvider> claims = REGISTERED.get(key);
        return new Composed(claims == null ? List.of() : claims);
    }

    /**
     * Any-true chain: registered claim adapters in registration order,
     * then the built-in spawn adapter behind the gate. The default config
     * (gate off, no registrations) answers false — {@link
     * ProtectionProvider#ALLOW_ALL} semantics until an admin enables the
     * adapter or a claim mod registers (#145 scope: no silent behavior
     * change).
     */
    private static final class Composed implements ProtectionProvider {

        private final List<ProtectionProvider> claims;

        Composed(List<ProtectionProvider> claims) {
            this.claims = claims;
        }

        @Override
        public boolean isRegionProtected(ServerPlayer player, ServerLevel level,
                Selection selection) {
            for (ProtectionProvider claim : claims) {
                if (claim.isRegionProtected(player, level, selection)) {
                    return true;
                }
            }
            return spawnEnabled.getAsBoolean()
                    && SPAWN.isRegionProtected(player, level, selection);
        }
    }
}
