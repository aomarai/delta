package com.aomarai.delta.client.ui.shell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Shell config file semantics (§32.16 "stored as versioned JSON in the
 * client config directory, per player ... size-capped, reset to
 * defaults ... export/import is data-only"). Pure java.nio: the game
 *-facing layer passes {@code FMLPaths.CONFIGDIR} and the player name;
 * every method is headless-unit-testable.
 *
 * <p>File layout: {@code <configDir>/delta/ui/<sanitized-player>-shell.json}
 * (§32.15 client-config convention). Load semantics: a MISSING file is
 * the first run — defaults, not a fallback (no reason, no flag). A
 * corrupt, oversized or unreadable file IS a fallback: defaults plus
 * the reason (§32.15 "always fall back to defaults on a bad file").
 * Save enforces the size cap and creates parent directories; import/
 * export are load/save against an arbitrary path (data only — never
 * world data, §32.16).
 */
public final class ShellStore {

    /** Load outcome: config plus fallback status and reason. */
    public record Loaded(ShellConfig config, boolean fellBackToDefault, String reason) {}

    private static final String SUBDIR = "delta/ui";

    private ShellStore() {}

    /** The per-player file path; the name is sanitized to a safe token set. */
    public static Path playerFile(Path configDir, String playerName) {
        if (configDir == null) {
            throw new IllegalArgumentException("configDir");
        }
        if (playerName == null || playerName.isBlank()) {
            throw new IllegalArgumentException("playerName");
        }
        String sanitized = playerName.replaceAll("[^A-Za-z0-9._-]", "_");
        return configDir.resolve(SUBDIR).resolve(sanitized + "-shell.json");
    }

    /** Load a file: missing → defaults (first run, no fallback); bad → defaults + reason. */
    public static Loaded load(Path file) {
        if (file == null) {
            return new Loaded(ShellConfig.defaults(), true, "null file path");
        }
        if (!Files.isRegularFile(file)) {
            // First run: defaults are the contract, not a failure (§32.16).
            return new Loaded(ShellConfig.defaults(), false, "");
        }
        try {
            long size = Files.size(file);
            if (size > ShellConfig.MAX_FILE_BYTES) {
                return new Loaded(ShellConfig.defaults(), true,
                        "file exceeds size cap " + ShellConfig.MAX_FILE_BYTES);
            }
            String json = Files.readString(file, StandardCharsets.UTF_8);
            ShellConfigCodec.Result r = ShellConfigCodec.parse(json);
            return new Loaded(r.config(), r.fellBackToDefault(), r.reason());
        } catch (IOException e) {
            return new Loaded(ShellConfig.defaults(), true, "cannot read: " + e.getMessage());
        }
    }

    /**
     * Write the config (UTF-8, parents created). Returns the error
     * message when the write was refused — over the §32.16 size cap or
     * an IO failure — or empty on success.
     */
    public static Optional<String> save(Path file, ShellConfig config) {
        if (file == null || config == null) {
            return Optional.of("null file or config");
        }
        String json = ShellConfigCodec.serialize(config);
        if (json.getBytes(StandardCharsets.UTF_8).length > ShellConfig.MAX_FILE_BYTES) {
            return Optional.of("config exceeds size cap " + ShellConfig.MAX_FILE_BYTES);
        }
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(file, json, StandardCharsets.UTF_8);
            return Optional.empty();
        } catch (IOException e) {
            return Optional.of(e.getMessage());
        }
    }

    /**
     * Reset layout (§32.4 "reset with one click"): the dock tree goes
     * back to the ACTIVE preset's tree and floaters are cleared;
     * settings, theme and keybinds are untouched (that is
     * {@link #resetAll()}'s job).
     */
    public static ShellConfig resetLayout(ShellConfig config) {
        LayoutPresets.Preset preset = LayoutPresets.presetOrDefault(config.preset());
        return config.withDock(LayoutPresets.treeFor(preset), java.util.List.of(),
                preset.wire());
    }

    /** Reset everything (§32.16 "reset to defaults"). */
    public static ShellConfig resetAll() {
        return ShellConfig.defaults();
    }

    /** Export = write the config to an arbitrary path (data only, §32.16). */
    public static Optional<String> export(Path target, ShellConfig config) {
        return save(target, config);
    }

    /** Import = load from an arbitrary path with full fallback semantics. */
    public static Loaded importFrom(Path source) {
        return load(source);
    }
}
