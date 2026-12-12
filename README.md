# delta
A world editor for Minecraft that allows for Photoshop-esque editing of a world live, in-server.

## Lang distribution

Player-facing text travels as translation keys (§22.7), resolved in each
player's locale. `assets/delta/lang/en_us.json` ships with the **client**
module's resources — the client is the distribution unit that renders text,
and nothing server-side reads the file. Key layout: `delta.op_rejected.<CODE>`
/ `delta.op_hint.<CODE>` (composed by `DeltaMessages`, pinned by
`DeltaMessagesTest`), the command/status/history literals, and the client HUD
keys.
