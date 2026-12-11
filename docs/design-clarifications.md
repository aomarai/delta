# Design clarifications

The technical design document (`NeoForge Build Editor Technical Design`) lives outside this
repository (see AGENTS.md → Source of truth). While implementing against it, some design text
proved ambiguous in ways that caused real review friction. This file records the clarified
contracts that code review settled on, so future contributors — and review bots that never see
the design document — get the resolution without re-deriving it.

Each entry cites the design section, the gap, what went wrong, the resolved contract, the
implementation reference, and suggested text for the canonical document. When the design document
is revised, entries fold into it and are removed here.

## CL-1 — Console-originated edits record no history (§8.1, §8.2, §19.5)

- **Design text:** §8.2 defines a "per-player history stack" with a byte cap; §19.5 says all
  commands work from the server console, with audit entries attributed to the console. Issue #59's
  body said "every edit applied" — looser than the design text.
- **Gap:** The design never says whether console edits enter a history stack.
- **What went wrong:** The #63 review (Sourcery) flagged "console edits bypass inverse capture"
  as a finding, twice.
- **Resolved contract:** History is per-player (§8.2). Console edits have no player owner, so
  they record no history; their trail is the §25 audit log with console attribution (§19.5).
  Symmetrically, `/edit undo` from the console is planned to be a typed rejection: the console
  has no stack of its own (issue #61).
- **Implementation:** `HistoryStore` javadoc (`server`); issue #60 lists it as a documented
  decision.
- **Suggested design text (§8.2):** "The history stack is per player. Edits executed from the
  server console are not recorded in a history stack; they remain attributable through the audit
  log (§19.5)."

## CL-2 — §8.3 fingerprints cover after-state block descriptors only (§8.3, ADR-14)

- **Design text:** §8.3 wants a "cheap fingerprint (hash) of the expected after-state per
  section"; ADR-14 says undo fingerprints exclude block entity data by default (register status
  was *Proposed*).
- **Gap:** The design does not say what the fingerprint hashes (block state? BE content? both),
  nor the consequence when BE content changes without a state change.
- **What went wrong:** The #63 review flagged that a BE-content-only change between edit and undo
  is invisible to the fingerprint, so a stale undo would pass the cheap check.
- **Resolved contract:** The fingerprint hashes the after-state's resolved block-state descriptor
  (registry name + properties) per changed local position — §8.3's "cheap" is the constraint and
  ADR-14's default holds. Two limits follow by design and are documented in `InverseCapture`'s
  javadoc: (a) BE-content-only changes leave the fingerprint unchanged — the undo's blob restore
  still applies the captured content, but the cheap pre-check cannot detect intervening
  content-only edits; (b) the per-position material is 32-bit —
  `BlockDescriptor.hashCode()` (name and properties mixed with 31×) widened into a 64-bit
  section mix — so two distinct descriptors sharing a 32-bit hashCode are indistinguishable,
  and collisions are not limited to 64-bit birthday collisions. The captured inverse
  (descriptors + blobs) remains the authoritative restore source; the fingerprint is only a
  fast pre-check.
  #61's undo must recompute fingerprints the same way (full resolved-state descriptor hash).
- **Implementation:** `InverseCapture` / `InverseAccumulator.recordChange` (#59, PR #63).
- **Suggested design text (§8.3):** "The fingerprint hashes the after-state block descriptors
  (registry name plus resolved properties) per changed position. Block-entity content changes
  that leave the block state unchanged do not alter the fingerprint; the per-position hash
  material is 32-bit, so distinct descriptors sharing it collide; the stored inverse remains
  authoritative."

## CL-3 — History is world-lifetime session state (§8.2, ADR-08)

- **Design text:** §8.2 defines an "in-memory per-player history stack" with a byte cap; it does
  not say how long entries live.
- **Gap:** Whether history survives world switches and server restarts.
- **What went wrong:** The #63 review (scoped to #60) flagged stale history leaking across
  worlds — the same player UUID in a different world would undo into the wrong world — and the
  #64 round 1 showed in-flight jobs leak the same way: surviving a server stop, they would
  record old-world captures into the next world.
- **Resolved contract:** History **and in-flight jobs** are per-world session state. An
  integrated server can open another world in-process under the same player UUIDs, so when the
  server session stops the store clears *and* every queued or running job is dropped — a
  surviving job would otherwise advance under the next world's ticks and record an old-world
  capture under the same UUID. Dropping releases each job's slot and writes its audit line; it
  sends no terminal reply, because the session ended and there is no connection to reply on. A
  dedicated server runs one world per process, where both steps are no-ops. Cross-restart
  persistence stays open under ADR-08 (§8.4).
- **Implementation:** `OpScheduler.onServerStopped` → `OpJob.dropAtServerStop()` per job, then
  `HistoryStore.clear()` (#60, PR #64).
- **Suggested design text (§8.2):** "The history stack and the in-flight job queue are
  per-world session state: both are dropped when the server session stops and neither crosses
  worlds."

## CL-4 — History-recording failure never displaces the terminal reply (§8.1, §22.6)

- **Design text:** §8.1 requires inverse capture at apply time; §4.1/§22.6 require exactly one
  terminal reply per job with typed errors.
- **Gap:** Failure handling of the history-recording step itself is unspecified.
- **What went wrong:** The #63 review (High) found that a throw during inverse construction could
  displace the terminal reply, and a retry path could double-record.
- **Resolved contract:** Recording is best-effort with respect to the reply. A failure (e.g.
  `E_TOO_LARGE` on a pathological old-state table) logs a structured error carrying the job id,
  costs the edit its undoability, and never changes the applied result or the terminal reply.
  Recording is at-most-once per job (guard flag plus catch).
- **Implementation:** `OpJob.recordHistory` (#59 fixup, PR #63).
- **Suggested design text (§8.1):** "History recording is best-effort: a recording failure is
  logged and costs the edit its undoability, but never displaces the job's terminal reply
  (§22.6) or rolls back applied work."

## CL-5 — Cap mechanics: accounting, eviction, notice (§8.2, §26.1)

- **Design text:** §8.2 wants a "byte cap" (unit undefined) and says "drop the oldest with a
  visible notice" (channel undefined); §26.1 reserves `limits.history_bytes_per_player`
  ("tens of MB").
- **Gap:** What counts toward the cap, the eviction order and termination rule, and what "visible
  notice" means concretely.
- **What went wrong:** The #64 review round 1 confirmed how load-bearing these details are — a
  misleading notice, erased history and map residue were all flagged, and all fixed. And #61
  (undo pops entries) plus any future compaction depend on the accounting being stable.
- **Resolved contract:**
  - **Accounting per entry:** the serialized inverse patch (FormatIO output — §20.3's
    canonical serialization; today's wire protocol carries selections and parameters, not
    patches) + block-entity blob sizes (`CompoundTag.sizeInBytes()`) + 8 bytes per section
    fingerprint. Changed positions are not stored separately: they are exactly the inverse's
    non-KEEP locals (§20.3 identity).
  - **Eviction:** after appending, drop oldest entries until the stack fits the cap; the running
    per-player total makes this O(evicted), not O(retained). An entry larger than the cap alone
    is **rejected without touching retained history** — the player is told that edit is not
    undoable. An emptied stack is removed from the map.
  - **Cap semantics:** the charged bytes are a *logical* accounting of serialized payload, not
    heap retention. Per-entry object overhead (records, deque nodes, shared descriptor
    references) rides on top as a small constant factor; the config key is documented as a
    serialized-payload cap for that reason.
  - **Notice:** an audit line carrying the job id, plus a player-facing §22.7 translation key
    sent as a system message — `delta.history.evicted` when older entries were dropped,
    `delta.history.not_undoable` when the new entry itself exceeded the cap. The player lookup
    is null-safe: a disconnected player, or the dev harness's fabricated players, legitimately
    resolve to no recipient.
  - **Cap source:** read from configuration at every record (§26.1 request-time pattern), so
    editing `delta-common.toml` takes effect without a restart.
- **Implementation:** `HistoryStore`, `OpJob.recordHistory` / `notifyEviction` /
  `notifyNotUndoable` (#60, PR #64); tests `HistoryStoreTest`.
- **Suggested design text (§8.2):** "An entry's size is its serialized inverse patch plus
  block-entity blob bytes plus fingerprint slots — a logical accounting of serialized payload,
  not of heap retention. When the cap is exceeded, oldest entries are dropped until the stack
  fits; an entry larger than the cap alone is not recorded. Every drop or rejection writes an
  audit record and sends the player a translated notice."

## Register cross-references

- **ADR-08** (history persistence default and retention): split — retention concretized by CL-3
  and CL-5; the persistence default stays open.
- **ADR-14** (undo fingerprints exclude block entity data): adopted by the #59 implementation per
  CL-2.
- **CL-1 and CL-4 deliberately carry no ADR:** they clarify existing design text (§8.2/§19.5
  and §4.1/§22.6 respectively) rather than choosing between alternatives — ADRs record *new
  decisions* per AGENTS.md. If a future milestone revisits either policy, the revisit gets an
  ADR.