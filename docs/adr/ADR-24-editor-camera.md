# ADR-24: Editor camera moves the player; detached camera deferred

- **Status:** Accepted — recorded with the UI1 editor shell (#149, 2026-12-16)
- **Related:** design doc §32.2 (two-mode structure), §32.3 (mode structure —
  "Camera and server constraints (decision needed, ADR-24)"), §32.20 (risks —
  "Server-side constraints on the camera"), register ADR-24; ADR-07 (tools
  require creative mode); `docs/ui-shell.md`

## Context

The design doc proposes two candidate editor cameras (§32.3):

1. **Flight-attached**: "the editor camera moves the player using
   creative-style flight (with speed control and optional orbit around a
   pivot point), and a 'jump to block' action teleports the player where
   permissions allow."
2. **Detached**: "A true detached free camera is a later option limited to
   loaded chunks."

The constraint that decides between them is chunk streaming: "The server
only sends chunks near the player. A camera detached from the player would
see only what the client already has loaded" (§32.3). §32.20 carries the
same risk entry. UI1 needs a working camera now — the rail, docks and hint
bar are only meaningful while the builder can actually move around the
build — and the server-subject movement rules (AGENTS.md: never trust the
client; world mutation is server-thread only) apply to any camera choice.

## Decision

**Adopt option 1 for UI1: the editor camera is the player's own body.**

- Entering editor mode grants creative-style flight (`Abilities.mayfly` +
  `Abilities.flying`); the previous ability values are captured and
  restored when the editor closes (granted in the shell screen's first
  rendered frame, restored on exit and on screen close — idempotent).
- Movement stays **server-subject**: the client-side flight grant changes
  the local ability flags, and the server keeps validating movement as it
  does for any player. Nothing in the shell bypasses server checks.
- **Speed control, orbit-around-pivot and 'jump to block' are later
  phases** (UI2+ camera work), per the §32.3 proposal's own scoping.
- **A true detached free camera stays a later option, limited to loaded
  chunks** — it is not implemented and UI1 ships no free-cam code paths.

## Revisit triggers

- Chunk-streaming findings (§32.20) show a detached camera can be made
  sound (prefetch beyond the player's vicinity, or a client-side request
  channel for the regions the camera covers).
- UI2+ camera work lands orbit/jump-to-block and the attached camera hits
  its usability ceiling.
- Server movement validation and the granted-flight abilities conflict in
  practice (e.g. anti-cheat or plugin interference) — then the grant needs
  a server-side counterpart.
- User research shows builders expect a free camera more than they expect
  chunk-accurate rendering.

## Consequences

- Builders get flight mobility the moment the editor opens; no chunk
  streaming work is needed for UI1.
- The camera and the body are the same object: screenshots, previews and
  any world-visible effect stay anchored to where the player actually is —
  consistent with §32.3's "a camera detached from the player would see
  only what the client already has loaded".
- Leaving the editor restores the exact prior ability state, so creative
  play outside the editor is untouched (ADR-07's mode requirements still
  govern tool use, which the shell enforces separately).
- Deferring orbit/jump-to-block means some §32.2 workflows (precise
  repositioning) wait for UI2+; the hint bar and mode indicator surface
  the current state so the limitation is visible, not silent.
