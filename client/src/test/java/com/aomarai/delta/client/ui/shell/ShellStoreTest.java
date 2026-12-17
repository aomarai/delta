package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.client.ui.dock.DockNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * §32.16 file semantics: per-player path sanitization, first-run vs
 * corrupt distinction, the size cap on read AND write, reset levels and
 * data-only export/import — all headless against a temp dir.
 */
class ShellStoreTest {

    @Test
    void playerFileSanitizesTheName(@TempDir Path dir) {
        Path file = ShellStore.playerFile(dir, "Test Player[1]");
        assertEquals("delta/ui/Test_Player_1_-shell.json",
                dir.relativize(file).toString().replace('\\', '/'));
        assertThrows(IllegalArgumentException.class, () -> ShellStore.playerFile(dir, " "));
        assertThrows(IllegalArgumentException.class, () -> ShellStore.playerFile(dir, null));
    }

    @Test
    void missingFileIsFirstRunNotFallback(@TempDir Path dir) {
        ShellStore.Loaded loaded = ShellStore.load(
                ShellStore.playerFile(dir, "Steve"));
        assertFalse(loaded.fellBackToDefault(), "first run is not a fallback");
        assertEquals("", loaded.reason());
        assertEquals(ShellConfig.defaults(), loaded.config());
    }

    @Test
    void saveLoadRoundTrips(@TempDir Path dir) {
        ShellConfig config = new ShellConfig("high-contrast", true, 125, false, true,
                false, false, "hold", true, "terrain",
                new DockNode.Split(DockNode.Split.Orientation.HORIZONTAL, 0.5,
                        new DockNode.Panel("a"), new DockNode.Panel("b")),
                List.of(new FloatingWindow(5, 6, 100, 80, false,
                        new DockNode.Panel("floated"))),
                Map.of(DefaultKeybinds.REDO, new Keybind(DefaultKeybinds.REDO, 90,
                        Keybind.MOD_ALT_NAME)),
                OnboardingState.fresh(), true);
        Path file = ShellStore.playerFile(dir, "Steve");
        assertTrue(ShellStore.save(file, config).isEmpty());
        ShellStore.Loaded loaded = ShellStore.load(file);
        assertFalse(loaded.fellBackToDefault(), loaded.reason());
        assertEquals(config, loaded.config());
    }

    @Test
    void saveCreatesParentDirectories(@TempDir Path dir) {
        Path nested = dir.resolve("deep/nested/file.json");
        assertTrue(ShellStore.save(nested, ShellConfig.defaults()).isEmpty());
        assertTrue(Files.isRegularFile(nested));
    }

    @Test
    void corruptFileFallsBackWithReason(@TempDir Path dir) throws IOException {
        Path file = ShellStore.playerFile(dir, "Steve");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{not json", StandardCharsets.UTF_8);
        ShellStore.Loaded loaded = ShellStore.load(file);
        assertTrue(loaded.fellBackToDefault());
        assertEquals(ShellConfig.defaults(), loaded.config());
        assertTrue(loaded.reason().contains("not valid JSON"), loaded.reason());
    }

    @Test
    void oversizedFileIsRefusedOnRead(@TempDir Path dir) throws IOException {
        Path file = ShellStore.playerFile(dir, "Steve");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "x".repeat(ShellConfig.MAX_FILE_BYTES + 1),
                StandardCharsets.UTF_8);
        ShellStore.Loaded loaded = ShellStore.load(file);
        assertTrue(loaded.fellBackToDefault());
        assertTrue(loaded.reason().contains("size cap"), loaded.reason());
    }

    @Test
    void oversizedConfigIsRefusedOnWrite(@TempDir Path dir) {
        // Floaters are unbounded — enough of them to cross the §32.16 cap.
        List<FloatingWindow> floaters = new ArrayList<>();
        for (int i = 0; i < 2000; i++) {
            floaters.add(new FloatingWindow(i % 500, i % 400, 240, 180, false,
                    new DockNode.Panel("p" + i)));
        }
        ShellConfig config = ShellConfig.defaults().withDock(
                ShellConfig.defaults().dockRoot(), floaters, "build");
        assertEquals(2000, config.floaters().size());
        assertTrue(ShellStore.save(dir.resolve("big.json"), config)
                .orElseThrow().contains("size cap"));
    }

    @Test
    void resetLayoutKeepsSettingsAndRestoresThePresetTree(@TempDir Path dir) {
        ShellConfig custom = new ShellConfig("light", true, 150, false, true, true,
                false, "hold", true, "terrain", new DockNode.Panel("custom"),
                List.of(new FloatingWindow(0, 0, 100, 100, false,
                        new DockNode.Panel("floating"))),
                Map.of(), OnboardingState.fresh(), true);
        ShellConfig reset = ShellStore.resetLayout(custom);
        assertEquals("light", reset.theme());
        assertEquals(150, reset.textScalePct());
        // #165: the settings half (incl. the builder flag) survives a reset.
        assertTrue(reset.builderAutoCreative());
        // #166: so does the onboarding state (settings-class data).
        assertEquals(custom.onboarding(), reset.onboarding());
        // #167: help mode is settings-class data — it survives too.
        assertTrue(reset.helpMode());
        assertEquals("terrain", reset.preset());
        assertEquals(LayoutPresets.treeFor(LayoutPresets.Preset.TERRAIN),
                reset.dockRoot());
        assertTrue(reset.floaters().isEmpty());
    }

    @Test
    void resetAllIsDefaults(@TempDir Path dir) {
        assertEquals(ShellConfig.defaults(), ShellStore.resetAll());
    }

    @Test
    void exportImportIsDataOnlyFileCopy(@TempDir Path dir) {
        ShellConfig config = ShellConfig.defaults();
        Path export = dir.resolve("export/shell-export.json");
        assertTrue(ShellStore.export(export, config).isEmpty());
        ShellStore.Loaded imported = ShellStore.importFrom(export);
        assertFalse(imported.fellBackToDefault(), imported.reason());
        assertEquals(config, imported.config());
    }
}
