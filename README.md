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

Module jars are build outputs, not individually installable mods: the
adapter jar (`delta-1.0.0.jar`) carries the mod entry (mods.toml) and its
own classes, while dev runs merge every module's classes and resources into
the delta mod's virtual jar through MOD_CLASSES. A shipped installation
needs the full mod-jar assembly — the mod-packaging question deferred from
the #89 triage — and its distribution set must include the client module's
resources so the keys above resolve.
