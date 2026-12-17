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

## CL-6 — Undo semantics: consumption, atomic check, arrival gating (§8.1, §8.2, §8.3)

- **Design text:** §8.1 requires inverse capture at apply time and says "undoing means
  applying the inverse patch through the same budgeted pipeline"; §8.2 defines the per-player
  stack with a byte cap; §8.3 wants a cheap fingerprint pre-check and, on mismatch, offers the
  player partial / force / cancel choices.
- **Gap:** Whether an undone entry leaves the stack (is redo a thing?); whether the §8.3 check
  is per entry or atomic across a multi-entry undo; how a server-side command must behave
  when §8.3's interactive offers need a client that M3 does not have; and how undo consumes
  rate limiting and job-cap resources.
- **What went wrong:** The #61 implementation had to settle all of them to ship `/edit undo` —
  §8.3's offered choices assume an interactive client, and §8.2 never says whether an undone
  entry leaves the stack.
- **Resolved contract:**
  - **Consumption:** an undone entry leaves the history — each entry is removed as its
    inverse is successfully submitted, so a mid-batch pipeline rejection leaves the
    remaining entries in place, and a FAILED undo job re-records its consumed entry
    best-effort (an undo job otherwise records no history — redo retention is out of M3
    scope; a revisit needs an ADR). Issue #61's "the forward patch is retained for a
    later redo (out of scope here)" is ambiguous; the M3 reading is that retention
    lands together with redo: the issue's own test list carries no retention case, and
    retention needs its own storage design and cap accounting (CL-5, the ADR-08 split)
    that AGENTS.md reserves for an ADR.
  - **Atomic §8.3 check:** `/edit undo [n]` pre-checks EVERY entry's fingerprints against the
    current world before ANY entry is consumed or submitted. Any mismatch refuses the whole
    batch with the typed `E_CONFLICT` (§22.6) and the history stays intact — no partial undo.
    §8.3's interactive choices (partial / force / cancel) are client-side UX; the M3 server
    refuses with the typed code and its existing hint key.
  - **Gate:** the `delta:editor.history.undo` node or an operator level of at least
    `DEFAULT_OPERATOR_LEVEL`, WITHOUT the creative gate (§19.4 explicit grant, §19.5
    trusted-operator default). The console is refused with `E_NOT_PERMITTED` — it has no stack
    of its own (CL-1); undoing other players' history is M8 admin tooling
    (`editor.history.others`).
  - **Arrival gating:** one rate token per invocation, consumed on arrival regardless of the
    outcome (§26.1 — the fill command's semantics); the `E_QUOTA` feedback waits behind the
    busy checks, mirroring `decide()`'s order (permissions before resource caps). The batch
    must fit BOTH the per-player cap and the global active-job cap before any submission —
    `JobTracker.acquire` is uncapped, admission enforces the caps — and both checks run
    before the conflict scan, so a refused batch never pays for the scan.
  - **Check purity:** an unloaded section is unverifiable and refuses — the production
    adapter answers per-section chunk presence, so a recorded air after-state can never pass
    vacuously against an unloaded column the apply job would force-load and clobber. The
    check is a point-in-time pre-check (§8.3 "cheap pre-check, not an audit"); the apply
    window between check and job completion is inherent to the design, and the forward fill
    path has no check at all — undo narrows the exposure without eliminating it. Per-unit
    re-verification would need per-position expected post-descriptors (a capture format
    change) — future design input. The apply loop's no-op skip excludes blob-only divergence
    (CL-2's limit): a position whose current state already equals the restored state is
    neither rewritten nor restored.
  - **Same pipeline:** each entry applies through the same scheduler, budget, reply protocol
    and slot accounting as any edit (§8.1), newest first — FIFO submission preserves order.
  - **Dimension binding:** entries are recorded per world dimension; an entry from another
    dimension refuses the batch with `E_CONFLICT` — the fingerprints describe that world,
    not this one (§8.3's "undo anyway" is client-side UX over the typed code).
  - **Overlapping batches:** per-section fingerprints cannot express chained expectations —
    when two entries changed the same position, the batch falsely refuses (the newer
    entry's post-state overwrote what the older entry's fingerprint expects). Sequential
    single undoes, newest first, always work: each check sees its own entry's post-state.
    §8.3's existing hint ("try a partial undo") is the design's own guidance; per-position
    expected hashes would fix the batch case (capture growth per CL-5 accounting) — future
    design input.
  - **Explicit deny:** `PermissionSet.hasPermission` is boolean — an explicit deny is
    indistinguishable from absence at the fact-extraction level, so §19.4's
    deny-overrides precedence cannot be honored until the M8 permission adapter lands.
    Every existing gate (`editor.use`, `editor.survival`) shares this property; undo
    introduces no new inconsistency.
- **Implementation:** `EditCommands.undo`, `UndoConflictCheck`, `HistoryStore.newest` /
  `remove`, `OpPipeline.executePatch`, `OpJob.forUndo` / `reRecordUndoIfFailed` (#61); tests
  `UndoConflictCheckTest`, `HistoryStoreTest`, `OpAdmissionTest`.
- **Suggested design text (§8.3):** "Undo consumes entries as their inverses are submitted:
  a multi-entry undo checks every entry against the current world — and its recorded
  dimension — before consuming any; any mismatch refuses the whole batch with the typed
  conflict code and the history stays intact. Each submitted entry is removed from the
  stack; an undone edit is not otherwise re-recorded, and a job that fails mid-apply
  re-records its entry best-effort. The partial / force / cancel offers are client-side UX
  over the typed refusal. Undo consumes one rate-limit token per invocation on arrival; the
  batch must fit the player's and the server's job caps before submission."

## CL-7 — M4 milestone scope for the §26.4 metrics and the §21.10 adaptive budget (§26.4, §21.10, §12)

- **Design text:** §26.4 lists the full observability set — "blocks applied per second, per job
  and overall; milliseconds spent editing per tick (p50 and p95); server tick duration with and
  without edit work; queue depth and oldest job age; retained bytes; allocation rate; rejection
  counts by code; chunk loads" — and says it is "exposed through a command." §21.10 specifies an
  adaptive budget "clamp(base × headroom_factor, min, max)" to be "tuned with the benchmark
  harness." §12's M4 exit is "1M-block edit keeps p95 tick time under target; numbers recorded."
- **Gap:** The design never milestone-scopes the observability build: it does not say which
  §26.4 metrics must exist when the budgeted scheduler lands (M4), nor whether the adaptive
  budget keys ship before the benchmark numbers that tune them exist.
- **What went wrong:** Pre-emptive — an unscoped §26.4 reads as "all of it, in M4," and shipping
  the adaptive keys first would put config that §21.10 itself says must be tuned by the M4
  benchmark into the file un-tuned (dead config, against §26.1's read-at-use provenance rule).
- **Resolved contract:** M4 (#68) lands the collector and the internal seams: tick duration with
  and without edit work, per-tick edit ms (p50/p95 over a bounded window), blocks per second
  overall, queue depth and oldest job age, and rejection counts by code. Deferred until the
  benchmark numbers exist, per §21.10's own tuning dependency: the metrics command exposure,
  allocation rate, chunk-load counters, and the adaptive-budget keys (`scheduler.min_budget_ms`,
  `scheduler.max_budget_ms`, `integrated_server_factor`) with the clamp math. Already covered
  elsewhere: per-job blocks/sec rides the completion payload (blocksDone + durationMs, §20.4);
  retained bytes are accounted by `HistoryStore` (CL-5, #60).
- **Implementation:** `TickMetrics` javadoc (`server`); issue #68's scope list.
- **Suggested design text (§26.4):** "The metrics collector lands incrementally with the
  budgeted scheduler; the command exposure, allocation rate and chunk-load counters land with a
  later milestone. The adaptive budget's min/max keys and clamp math are enabled once the
  benchmark-tuned defaults exist (§21.10)."

## CL-8 — Cancellation is deferred; the release hook covers every terminal path (§21.15, §21.13)

- **Design text:** §21.15 defines cooperative cancellation of a running job; §21.13 says jobs
  hold load tickets for the duration and release them on completion, cancellation and failure.
- **Gap:** The design assumes a cancellation path exists to release job-owned tickets; the
  implementation has none — cancellation is not part of any shipped milestone's scope.
- **What went wrong:** The #69 review (Sourcery) asked `OpJob` to "release tickets on
  cancellation" — there was no cancellation path to hook into.
- **Resolved contract:** Cancellation is unimplemented (M2 stub): `/edit cancel` parses the job
  id, writes the audit entry, and ignores it (`EditCommands.cancel`, documented as a stub in
  M2). Ticket release is centralized in `OpJob.releaseTickets()`, called from `advance()`'s
  finally block, which covers every terminal path that exists today: completion, typed
  `DeltaException`, and unexpected `RuntimeException`. Column tickets are refcounted across
  jobs (shared pins, PR #73 fixup): each job holds only its own shares, so a future
  cancellation drops exactly those shares and never a co-located job's pin. When §21.15 lands,
  cancellation ends jobs through the same finally hook (or drops their shares explicitly); the
  refcounting makes either safe.
- **Implementation:** `OpJob.releaseTickets` / `COLUMN_TICK_REFS` (`server`, #69/PR #73);
  `EditCommands.cancel` (#152 UI4: implemented — see the update below).
- **Implementation update (#152 UI4):** §21.15 landed. `/edit cancel [job]` is implemented
  (owner-or-console scope; the job fails terminally with the typed `E_CANCELLED`, partial
  capture stays undoable) and `/edit pause` / `/edit resume` ship alongside as first-class
  job states (§31.14). Cancellation ends jobs through the predicted finally hook: the flag
  is consumed at the loop top of `OpJob.advance`, `failTerminal` runs, and `releaseTickets()`
  drops only the job's own refcounted shares — the column tickets of a co-located job are
  untouched. An admin player cancelling OTHERS' jobs through a player command remains
  recorded follow-up (the console covers the admin path today). #170 sharpened the
  record: the §19.4/§34.8.7 node family has no atom for job administration (EditorNodes
  carries tool, history, clipboard and bypass atoms only), so a player-facing admin
  cancel needs a sanctioned permission node (e.g. `editor.jobs.others`) first. The
  console stays the admin route until such a node lands.
- **Suggested design text (§21.15):** "Cooperative cancellation ends a job through the same
  release hook as completion and failure. Shared column tickets are refcounted, so a cancelled
  job releases only its own shares."

## CL-9 — The standalone palette wire format is removed; §20.2's concept is realized by SectionDelta (§20.2, M1)

- **Design text:** §20.2 ("Block state descriptors and the session palette") realizes the
  palette as a small local palette per section delta, backed by the global descriptor
  table; the M1 core list (design L796) names "block palette" among its deliverables.
- **Gap:** The M1 list produced `BlockPalette` — a standalone open-addressing state-id
  table with its own MAGIC/CRC wire framing (252 lines). By M4 it had zero production
  consumers: the §20.2 concept is realized inside `SectionDelta` local palettes plus the
  global `BlockDescriptor` table, and no section encoding references a standalone palette
  class. The sibling dead surface `PatchSink` (zero implementations; the server applies
  patches directly through `OpJob`) shared the same fate.
- **What went wrong:** The audit (#83) found both files referenced only by their own test
  (BlockPalette) or not at all (PatchSink) — dead surface shipping in `:core` for three
  milestones.
- **Resolved contract:** `BlockPalette`, `BlockPaletteTest` and `PatchSink` are deleted.
  The §20.2 concept stands as written — section-local palettes carry the per-section state
  set and the global descriptor table carries identity. If a future milestone needs a
  standalone palette wire format (schematics, world-gen export), reintroduce it per §20.2;
  the design text is unchanged.
- **Implementation:** deletions in `core` (#83).

## CL-10 — S2COpRejected's derivable key strings stay on the wire until the first protocol bump (§20.5, §22.7)

- **Design text:** §20.5 makes the typed `ErrorCode` the rejection channel, and §22.7 requires
  player-facing text to travel as translation keys resolved client-side in the client's locale.
- **Gap:** `S2COpRejected` also carries `userMessage` and `hint` strings. They are keys
  (`delta.op_rejected.<CODE>` / `delta.op_hint.<CODE>`, composed server-side by
  `DeltaMessages`), but they are fully derivable from the `ErrorCode` already on the wire —
  redundant bytes on every rejection, and a second place the key layout can drift. The payload
  javadoc already documents the strings as keys-only (§22.7).
- **What went wrong:** The #89 network cleanup (audit) flagged the duplication while removing
  the module cycle. Trimming the fields is a breaking wire-format change: schema, codec, and
  every consumer shift at once, and `PROTOCOL_VERSION` must bump (§6.1).
- **Resolved contract (deferred):** The fields stay until the first protocol bump — M5, whose
  client is the first real consumer of rejections, lands against the trimmed payload. No client
  exists before M5, so nothing in-repo breaks in the interim.
- **Implementation:** `S2COpRejected` (`network`); server-side composition via
  `DeltaMessages.messageKey`/`hintKey` at the reject paths (`OpPipeline`, `OpAdmission`,
  `EditCommands`).
- **Suggested design text (§20.5):** "Rejections carry the typed ErrorCode only; player-facing
  text is resolved client-side from lang keys derived from the code."
- **Status (landed, #107 / protocol v3):** `S2COpRejected` trimmed to
  `(protocolVersion, requestId, errorCode)`; schema snapshot regenerated; the server reject
  paths (`OpPipeline`, `OpRequestHandler`) send the code only and `EditCommands.feedbackPayload`
  derives keys via `DeltaMessages` at render time. `OpAdmission.Rejection` keeps its composed
  keys — the command channel renders server-side from one layout source, and the wire no
  longer carries derivable strings. The suggested design text above now holds as written.

## CL-11 — Non-player command sources keep console trust and the console label until M8 (§19.5, §25.3)

- **Design text:** §19.5 defines the `/edit` command tree as runnable from the server console —
  the trusted operator channel — and §25.3's audit table attributes console entries to the console.
  Neither addresses command blocks or other non-player command sources.
- **Gap:** Every source that is not a `ServerPlayer` falls back to `CONSOLE_FACTS` (OWNERS
  permission, no rate limit, no job slot) and to the `"console"` audit label, so a command-block op
  runs with console trust and is audited as console work.
- **What went wrong:** The #85 accept-line unification (PR #94) made the label visible on accepted
  ops; Sourcery review flagged the attribution there (comment 4894720244). The reject path has
  always shared it — the format change surfaced the gap, it did not create it.
- **Resolved contract (deferred, tracked):** Non-player command sources keep console trust and the
  console audit label until the §19.5 permission table (M8) gives them their own identity and
  gates. Issue #95 tracks the fix; console attribution itself stays per CL-1.
- **Implementation:** `EditCommands.CONSOLE_FACTS` and the `playerOf` fallbacks (`fill`,
  `queryDenial`); the `actorId` audit helper.
- **Suggested design text (§19.5):** "Command sources other than players and the dedicated-server
  console (command blocks and the like) are gated by the permission table and audited under their
  own identity."

## CL-12 — Confirm dialog stats: five computed fields + the undo line; skipped/mode recorded (§32.12, §31.14)

- **Design text:** the §32.12 example dialog (:4537-4544) lists Sections, Chunks to load,
  Block entities, Skipped (not generated), Mode, Estimated time and Undo space; :4561-4562
  requires a confirm dialog stating exactly what will change, how big it is, and how to undo.
- **Gap:** two example fields have no source in the shipped tool set. "Skipped (not
  generated)" needs a per-block chunk-generation evaluation at estimate time — the #152
  estimate seam computes aggregate plan stats (sections, chunks-to-load, block entities,
  undo bytes, ETA) plus warnings; "Mode: Smooth" names a shape/brush mode that does not
  exist yet (FillSettings/ReplaceSettings carry block descriptors only).
- **Resolved contract:** the #152 dialog ships the five computed stats, the estimate
  warnings and an undo line in EVERY branch ("Undo: /edit undo restores this edit." —
  :4561-4562 compliance; every dialog state commits through the same undoable path).
  "Skipped (not generated)" returns with chunk-generation evaluation in the estimate seam;
  "Mode" returns with shape/brush modes (UI3+). The case the skipped field would warn
  about — an op that cannot reach far boxes — already surfaces as a dialog-routed estimate
  rejection (E_UNLOADED; mask evaluation is replace-only).
- **Implementation update (#170):** the skipped field was RE-RECORDED rather than
  implemented, for two reasons. (1) Delta never skips: an admitted job's park takes a
  load ticket per column, so the chunk system loads OR GENERATES the column as the job
  applies (§21.13, `S2CEditEstimate`'s javadoc) — a literal skipped-counter is always 0,
  dead surface (CL-9 precedent). (2) The "unloaded vs ungenerated" split is not cheaply
  measurable at request time: a pruned holder makes an unvisited column
  indistinguishable from a generated-but-unloaded one without a region-disk scan (I/O
  on the request path — "measure, do not guess"). The far-box danger already surfaces
  typed: replace's plan-time E_UNLOADED pre-check and a running job's park timeout
  (dialog-routed rejection). Revisit trigger: #47 backpressure — when a load budget
  can actually refuse or skip work, the field becomes real. "Mode" was likewise
  re-confirmed out of scope: M6-c's placement modes (RAW/SMART/STRICT_EVENTS) are
  config-only event semantics, not the dialog's user-chosen shape/brush mode; the
  trigger stays the shape/brush mode catalog milestone.
- **Implementation:** `drawConfirmDialog` body lines + `delta.ui.confirm.undo` (client,
  #152); `EditEstimateHandler` stat fields (server, #152).

## CL-13 — Progress phases are the three the job loop actually runs; remote job-control acks stay in-JVM (§31.14, §32.7)

- **Design text:** §31.14's progress line lists "current phase (waiting for chunks,
  applying, lighting, finalizing)"; §32.7's Jobs panel implies the client sees job
  state changes (pause/resume) promptly.
- **Gap:** Delta's job loop has no lighting stage — light updates ride vanilla's inline
  block-change notifications inside the apply step, never a phase of their own. And
  pause/resume acknowledgement rides `DeltaFeedback.OpJobControl`, an in-JVM queue
  record with no wire footprint (§6.1): on a dedicated server the remote client's
  command still pauses the job, but its Jobs panel gets no optimistic ack.
- **Resolved contract:** the wire phase (`JobPhase`, protocol v7, #170) carries the
  three observable stages — WAITING_FOR_CHUNKS, APPLYING, FINALIZING — and the
  design's lighting phase is recorded here rather than sent as dead surface (CL-9
  precedent). Remote acks stay deferred: they need a C2S job-control channel plus an
  S2C ack payload (a protocol-shaped change), and the single-client in-JVM bridge
  covers the documented topology today (UI1/UI2).
- **Revisit trigger:** a milestone sanctioning the wire work for remote job control
  (#47 backpressure is the natural home), or a design revision giving Delta jobs a
  lighting stage of their own.
- **Implementation:** `JobPhase` / `S2CProgress.phase` (network, v7); `OpJob.currentPhase`
  transitions in `advance()` (server); `JobBoard.Row.phase` → the Jobs panel stats line
  (client, #170).

## Register cross-references

- **ADR-08** (history persistence default and retention): split — retention concretized by CL-3
  and CL-5; the persistence default stays open.
- **ADR-14** (undo fingerprints exclude block entity data): adopted by the #59 implementation per
  CL-2.
- **CL-1, CL-4, CL-6, CL-7, CL-8, CL-9, CL-10, CL-11, CL-12 and CL-13 deliberately carry no ADR:** they clarify
  existing design text (§8.2/§19.5, §4.1/§22.6, §8.2/§8.3, and the §26.4/§21.10, §21.15/§21.13,
  §20.2/M1, §20.5/§22.7, §19.5/§25.3, §32.12 and §31.14/§32.7 milestone scopes respectively) rather than choosing between
  alternatives — ADRs record *new decisions* per AGENTS.md. If a future milestone revisits any
  of these policies, the revisit gets an ADR.