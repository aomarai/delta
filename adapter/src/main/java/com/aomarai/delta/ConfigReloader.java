package com.aomarai.delta;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.neoforged.fml.config.ConfigTracker;
import net.neoforged.fml.config.ModConfig;

/**
 * Runtime configuration reload (§19.5 {@code /edit admin reload}, #146):
 * re-reads a registered TOML file from disk and re-applies it to its
 * mod config, so file edits take effect without a restart — the same
 * use-time contract every other knob already honors (#47).
 *
 * <p>Mechanics (javap-verified against NeoForge 21.11.48 / FML loader
 * 10.0.36): the file bytes go through {@link ConfigTracker}'s
 * {@code acceptSyncedConfig} — FML's own supported path for accepting
 * TOML bytes into one mod config. It parses with the same nightconfig
 * TOML parser the normal load path uses (ParsingMode.REPLACE), hands
 * the result to the mod config's package-private setConfig, which
 * calls {@code IConfigSpec.acceptConfig} (correcting and saving the
 * file as FML always does) and then {@code ModConfigSpec.afterReload}
 * → {@code resetCaches(RestartType.NONE)}, so the next read goes to
 * the fresh values — and fires {@code ModConfigEvent.Reloading} on the
 * mod bus. Only the one mod's spec is touched; no other mod's config
 * is loaded. A malformed file fails during the parse, before anything
 * is handed to the spec, so a broken edit never half-applies. (The
 * {@code ILoadedConfig} seam itself is sealed to FML's package-private
 * {@code LoadedConfig}, so the synced-bytes path is the only public
 * way in.)
 *
 * <p>Server thread only (hard rule 3): the admin command that invokes
 * this runs on the server thread, and config is read by the request
 * paths there.
 */
public final class ConfigReloader {

    private ConfigReloader() {}

    /**
     * Re-reads {@code file} and applies it to {@code modConfig}. Throws
     * {@link UncheckedIOException} when the file cannot be read and
     * whatever the TOML parser raises on malformed content — the caller
     * (§19.5 reload row) turns the failure into a typed rejection.
     */
    public static void reload(ModConfig modConfig, Path file) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read Delta config file " + file, e);
        }
        ConfigTracker.acceptSyncedConfig(modConfig, bytes);
    }
}
