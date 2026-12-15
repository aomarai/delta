# Delta claim-mod author guide

Delta refuses edits into regions other mods claim, through one small
service interface (§23.2 of the design doc, §19.4 per-world
pluggability). This page is the contract for claim-mod authors: what to
implement, when to register, what your answer feeds, and how to validate
the integration. The matrix row it feeds lives in `docs/compatibility.md`.

## The seam

`com.aomarai.delta.server.ProtectionProvider` (public since #145):

```java
public interface ProtectionProvider {
    /** True when the selection intersects a region protected for this player. */
    boolean isRegionProtected(ServerPlayer player, ServerLevel level, Selection selection);
}
```

The contract (enforced by review, proven by the harness legs):

- **Cheap.** Admission calls your provider per op request, on the server
  thread. No I/O, no allocation in the hot path (the composition result
  is cached per dimension — Delta does not re-compose per request).
- **Side-effect free.** The answer feeds a typed rejection (`E_PROTECTED`,
  §22.6), never a world change. Throwing is a bug report, not a
  rejection.
- **Consistent.** Repeated calls with the same inputs must answer the
  same way; the audit trail and the player's retry depend on it.
- **Player-aware.** `player` is the acting player: claims that exempt
  owners, allies or trust lists answer per-player. `level` is the target
  dimension; `selection` is the (already validated) edit selection.

## Registering

```java
// Mod constructor (mod bus) — registration is expected BEFORE the first
// admission request. The registry maps are not concurrent.
DeltaClaims.register(level.dimension().identifier(), new MyClaimProvider());
```

- `DeltaClaims.register(Identifier dimension, ProtectionProvider)` —
  per-dimension, registration order preserved.
- Timing: mod constructors run before the server accepts ops; do not
  register lazily from a tick handler.
- Register once: re-registering appends to the chain and invalidates the
  cached composition.

## Composition semantics

For each dimension Delta composes ONE provider:

1. your registered adapters, in registration order — the chain answers
   **true on the first true** (any-true; short-circuits), so a protected
   region stays protected no matter what else says;
2. then the built-in spawn-protection adapter, behind the
   `protection.spawn_enabled` config gate (default off).

A rejection is one `E_PROTECTED` for the whole selection — Delta does not
report which adapter answered (source naming is deferred with the boolean
seam, §22.6 "if available"; the typed code is what the audit carries).

## What your answer feeds

- **Admission** (§19.4): `regionProtected && !bypassRegions` → rejected
  with `E_PROTECTED`; the player sees `delta.op_rejected.e_protected` +
  the hint `delta.op_hint.e_protected`. Players holding the
  `delta:editor.bypass.regions` node (admin-tier atom) bypass region
  protection.
- **Audit** (§25.3): every rejection is recorded with the full admission
  facts; a bypassed accepted op records the `Bypass used: regions` flag
  (`bypassUsed=regions` on the record). The dedicated audit file
  (`logs/delta-audit.log`) and the admin query rows (`/edit admin audit`,
  `/edit admin history <player> purge`) are operator tooling (#146).
- **Read-only operations are unaffected** — the gate is on mutating-op
  admission, per §19.4.

## A minimal worked example

```java
public final class SquareClaimProvider implements ProtectionProvider {
    // {minX, minY, minZ, maxX, maxY, maxZ} per claimed region — your mod's state.
    private final List<long[]> claims;

    @Override
    public boolean isRegionProtected(ServerPlayer player, ServerLevel level,
            Selection selection) {
        for (long[] c : claims) {
            boolean overlaps = selection.maxX() >= c[0] && selection.minX() <= c[3]
                    && selection.maxY() >= c[1] && selection.minY() <= c[4]
                    && selection.maxZ() >= c[2] && selection.minZ() <= c[5];
            if (overlaps && !myClaimExempts(player)) {
                return true;
            }
        }
        return false;
    }
}
```

Keep the geometry math in your own terms — Delta only passes the
selection and needs a boolean. (The built-in spawn adapter's
negative-coordinate/straddle/boundary discipline is the reference for
overlap math: `SpawnProtectionAdapterTest`.)

## Validating the integration

- **In-repo proof (automated):** the dev harness runs a fake claim mod
  exactly like this — a deterministic provider over a known box at
  NEGATIVE coordinates (signed-geometry proof), registered at harness
  start (the mod-bus moment). The E2E legs prove deny → bypass → audit
  flag → rows → purge (the `claim=` token on the `E2E OK` line). Copy
  that pattern to test your own mod against Delta headlessly.
- **Against a real claim mod (manual/nightly):** install the claim mod
  in the dev server (`./gradlew :adapter:runServer` with the mod on the
  classpath), claim a region, and drive `/edit fill` into it as a
  non-bypass player (expect the rejection keys) and as a bypass holder
  (expect acceptance + the audit flag). A real claim mod in CI is
  deliberately out (README decision 6: heavy, version-locked); a nightly
  lane against a pinned claim-mod release is the candidate home when
  that infrastructure exists.