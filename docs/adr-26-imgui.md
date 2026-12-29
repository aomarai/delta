# ADR-26: Dear ImGui overlay editor (supersedes ADR-22)

## Context

ADR-22 specified the editor shell as vanilla widgets. The shell
grew past what vanilla widgets express comfortably (29 window
types, docking, tool panels), and the reference design uses a
retained-mode immediate-mode GUI. The M11 spike (#228) proves the
integration on NeoForge 1.21.11.

## Decision

- **Dear ImGui** (Java bindings, client-only dependency) is the
  editor's UI framework for M11+. Bindings are fetched from the
  GitHub release at build time (`:client:downloadImgui`) — no
  Maven Central or JitPack access — into `build/imgui/`, never
  committed.
- **Custom backend over vanilla render passes**: input through
  vanilla GLFW (`ImGuiImplGlfw`, no SDL); rendering through
  `BufferBuilder` + `RenderPass` against the main render target
  with the vanilla `core/gui` shader. No third-party GL backend.
- **Font atlas** with glyph ranges (default + Latin-1 supplement),
  uploaded once through `CommandEncoder.writeToTexture`.
- **Frame budget**: one UI frame under 1 ms, measured with
  `System.nanoTime` around the backend frame (`ImguiFrameBudget`);
  the proof window displays the measured value.
- **Migration**: panel-by-panel behind a feature flag alongside
  `EditorShellScreen`; the old shell is deleted only after parity.
  The proof window is gated behind `-Ddelta.imguiSpike=1`.

## Consequences

- Client-only: the bindings load only in the client module; the
  dedicated server never sees ImGui (gate covers server tests).
- The backend is isolated in `client/ui/imgui/`; window types
  (#229) and panels (#232) build on it.
- ADR-22 is superseded; vanilla-widget decisions remain in force
  only for the pre-migration shell.
