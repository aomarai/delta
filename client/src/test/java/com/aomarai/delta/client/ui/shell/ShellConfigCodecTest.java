package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.client.ui.dock.DockNode;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * §32.16 shell config wire contract: versioned JSON round trip, embedded
 * dock trees and keybind overrides, and the §32.15 fallback — every bad
 * field degrades to defaults with a reason, never an exception.
 */
class ShellConfigCodecTest {

    @Test
    void defaultsRoundTrip() {
        ShellConfig defaults = ShellConfig.defaults();
        ShellConfigCodec.Result r =
                ShellConfigCodec.parse(ShellConfigCodec.serialize(defaults));
        assertFalse(r.fellBackToDefault(), r.reason());
        assertEquals(defaults, r.config());
    }

    @Test
    void syntheticConfigRoundTrips() {
        ShellConfig config = new ShellConfig(
                "light", true, 150, false, true, false, true, "toggle", true,
                "terrain",
                new DockNode.Split(DockNode.Split.Orientation.HORIZONTAL, 0.5,
                        new DockNode.Panel("tool_settings"),
                        new DockNode.TabGroup(List.of("history", "jobs"), 1)),
                List.of(new FloatingWindow(12, 34, 200, 120, true,
                        new DockNode.Panel("selection_info"))),
                Map.of(DefaultKeybinds.UNDO,
                        new Keybind(DefaultKeybinds.UNDO, 88, Keybind.MOD_CONTROL_NAME)),
                // #166: a NON-default onboarding state rides the same
                // round trip (set equality; wire order is sorted).
                new OnboardingState(true, false, Set.of("fill", "select")),
                // #167: help mode rides the same round trip.
                true);
        ShellConfigCodec.Result r =
                ShellConfigCodec.parse(ShellConfigCodec.serialize(config));
        assertFalse(r.fellBackToDefault(), r.reason());
        assertEquals(config, r.config());
    }

    @Test
    void helpModeIsAdditiveAndRoundTrips() {
        // #167: a NON-default helpMode rides the same round trip, and a
        // pre-#167 v1 document (no helpMode field) loads as off — the
        // additive-compat path every field since #162 follows.
        ShellConfig base = ShellConfig.defaults().withHelpMode(true);
        ShellConfigCodec.Result r =
                ShellConfigCodec.parse(ShellConfigCodec.serialize(base));
        assertFalse(r.fellBackToDefault(), r.reason());
        assertTrue(r.config().helpMode());
        JsonObject doc = ShellConfigCodec.toDocument(base);
        doc.getAsJsonObject("settings").remove("helpMode");
        ShellConfigCodec.Result legacy = ShellConfigCodec.parse(doc.toString());
        assertFalse(legacy.fellBackToDefault(), legacy.reason());
        assertFalse(legacy.config().helpMode());
    }

    @Test
    void emptyDockRoundTripsAsNullRoot() {
        // §32.4: every panel detached leaves a legitimate empty dock.
        ShellConfig config = ShellConfig.defaults().withDock(null, List.of(), "build");
        ShellConfigCodec.Result r =
                ShellConfigCodec.parse(ShellConfigCodec.serialize(config));
        assertFalse(r.fellBackToDefault(), r.reason());
        assertNull(r.config().dockRoot());
    }

    @Test
    void corruptJsonFallsBack() {
        ShellConfigCodec.Result r = ShellConfigCodec.parse("{oops");
        assertTrue(r.fellBackToDefault());
        assertEquals(ShellConfig.defaults(), r.config());
        assertTrue(r.reason().contains("not valid JSON"), r.reason());
    }

    @Test
    void unknownVersionFallsBack() {
        JsonObject doc = ShellConfigCodec.toDocument(ShellConfig.defaults());
        doc.addProperty("version", 99);
        ShellConfigCodec.Result r = ShellConfigCodec.fromDocument(doc);
        assertTrue(r.fellBackToDefault());
        assertTrue(r.reason().contains("unsupported version 99"), r.reason());
    }

    @Test
    void missingVersionFallsBack() {
        JsonObject doc = ShellConfigCodec.toDocument(ShellConfig.defaults());
        doc.remove("version");
        assertTrue(ShellConfigCodec.fromDocument(doc).fellBackToDefault());
    }

    @Test
    void unknownPresetFallsBack() {
        JsonObject doc = ShellConfigCodec.toDocument(ShellConfig.defaults());
        doc.addProperty("preset", "wobbly");
        ShellConfigCodec.Result r = ShellConfigCodec.fromDocument(doc);
        assertTrue(r.fellBackToDefault());
        assertTrue(r.reason().contains("unknown preset"), r.reason());
    }

    @Test
    void textScaleOutOfBoundsFallsBack() {
        // §32.13: 75..200 — the record validates, the codec falls back.
        JsonObject doc = ShellConfigCodec.toDocument(ShellConfig.defaults());
        doc.getAsJsonObject("settings").addProperty("textScalePct", 50);
        ShellConfigCodec.Result r = ShellConfigCodec.fromDocument(doc);
        assertTrue(r.fellBackToDefault());
        assertTrue(r.reason().contains("textScalePct"), r.reason());
    }

    @Test
    void missingThemeFallsBack() {
        JsonObject doc = ShellConfigCodec.toDocument(ShellConfig.defaults());
        doc.remove("theme");
        assertTrue(ShellConfigCodec.fromDocument(doc).fellBackToDefault());
    }

    @Test
    void badEmbeddedDockFallsBack() {
        // The dock document is validated by the UI0 codec; its failure
        // surfaces through the shell config's own fallback.
        JsonObject doc = ShellConfigCodec.toDocument(ShellConfig.defaults());
        doc.getAsJsonObject("dock").addProperty("version", 7);
        ShellConfigCodec.Result r = ShellConfigCodec.fromDocument(doc);
        assertTrue(r.fellBackToDefault());
        assertTrue(r.reason().contains("dock:"), r.reason());
    }

    @Test
    void badFloaterFallsBack() {
        JsonObject doc = ShellConfigCodec.toDocument(ShellConfig.defaults());
        com.google.gson.JsonArray floaters = new com.google.gson.JsonArray();
        JsonObject f = new JsonObject();
        f.addProperty("x", 0);
        f.addProperty("y", 0);
        f.addProperty("w", 0); // invalid size
        f.addProperty("h", 100);
        f.addProperty("collapsed", false);
        f.add("content", com.aomarai.delta.client.ui.dock.DockLayoutCodec
                .treeToJson(new DockNode.Panel("x")));
        floaters.add(f);
        doc.add("floaters", floaters);
        assertTrue(ShellConfigCodec.fromDocument(doc).fellBackToDefault());
    }

    @Test
    void unknownKeybindActionFallsBack() {
        JsonObject doc = ShellConfigCodec.toDocument(ShellConfig.defaults());
        // Force an unknown action through the embedded keybind document.
        JsonObject kb = new JsonObject();
        kb.addProperty("version", KeybindCodec.CURRENT_VERSION);
        JsonObject binds = new JsonObject();
        JsonObject b = new JsonObject();
        b.addProperty("key", 65);
        b.addProperty("modifier", "NONE");
        binds.add("ui.nope", b);
        kb.add("binds", binds);
        doc.add("keybinds", kb);
        ShellConfigCodec.Result r = ShellConfigCodec.fromDocument(doc);
        assertTrue(r.fellBackToDefault());
        assertTrue(r.reason().contains("keybinds:"), r.reason());
        assertTrue(r.reason().contains("ui.nope"), r.reason());
    }

    @Test
    void defaultsRejectBadConstruction() {
        assertThrows(IllegalArgumentException.class,
                () -> new ShellConfig("neon", false, 100, true, false, true, false,
                        "hold", false, "build", null, List.of(), Map.of(),
                        OnboardingState.fresh(), false));
        assertThrows(IllegalArgumentException.class,
                () -> new ShellConfig("dark", false, 300, true, false, true, false,
                        "hold", false, "build", null, List.of(), Map.of(),
                        OnboardingState.fresh(), false));
        assertThrows(IllegalArgumentException.class,
                () -> new ShellConfig("dark", false, 100, true, false, true, false,
                        "hold", false, "build", null, List.of(),
                        Map.of("ui.nope", new Keybind("ui.nope", 65, "NONE")),
                        OnboardingState.fresh(), false));
        // #164: the quick menu mode is validated like every setting.
        assertThrows(IllegalArgumentException.class,
                () -> new ShellConfig("dark", false, 100, true, false, true, false,
                        "push-to-open", false, "build", null, List.of(), Map.of(),
                        OnboardingState.fresh(), false));
        // #166: the onboarding state is validated like every field.
        assertThrows(IllegalArgumentException.class,
                () -> new ShellConfig("dark", false, 100, true, false, true, false,
                        "hold", false, "build", null, List.of(), Map.of(),
                        null, false));
    }

    @Test
    void onboardingIsAdditiveAndLegacyDocsStayLenient() {
        // #166: a pre-#166 v1 document (no onboarding field) loads as
        // fresh — the additive-compat path every field since #162
        // follows: no migration, version stays 1.
        ShellConfig base = ShellConfig.defaults();
        JsonObject doc = ShellConfigCodec.toDocument(base);
        doc.remove("onboarding");
        ShellConfigCodec.Result legacy = ShellConfigCodec.parse(doc.toString());
        assertFalse(legacy.fellBackToDefault(), legacy.reason());
        assertEquals(OnboardingState.fresh(), legacy.config().onboarding());
        // Wrong-typed fields and non-string seenHints entries are
        // lenient too — the document still loads, the bad bits default.
        JsonObject bad = new JsonObject();
        bad.addProperty("overlayDone", "yes");
        JsonArray hints = new JsonArray();
        hints.add(new JsonPrimitive(42));
        hints.add(new JsonPrimitive("fill"));
        bad.add("seenHints", hints);
        doc.add("onboarding", bad);
        ShellConfigCodec.Result lenient = ShellConfigCodec.parse(doc.toString());
        assertFalse(lenient.fellBackToDefault(), lenient.reason());
        assertFalse(lenient.config().onboarding().overlayDone());
        assertFalse(lenient.config().onboarding().tipDismissed());
        assertEquals(Set.of("fill"), lenient.config().onboarding().seenHints());
        // A top-level wrong-typed onboarding reads as fresh.
        doc.add("onboarding", new JsonPrimitive("nope"));
        ShellConfigCodec.Result typed = ShellConfigCodec.parse(doc.toString());
        assertFalse(typed.fellBackToDefault(), typed.reason());
        assertEquals(OnboardingState.fresh(), typed.config().onboarding());
    }

    @Test
    void mouseSwapIsAdditiveAndLegacyDocsStayLenient() {
        ShellConfig base = ShellConfig.defaults();
        // #162: an additive settings field — swap ON survives the codec.
        ShellConfig on = base.with(base.reduceMotion(), base.textScalePct(),
                base.railExpanded(), base.hintPinned(), base.hudVisible(),
                true, base.theme());
        assertTrue(on.mouseSwapButtons());
        ShellConfigCodec.Result round =
                ShellConfigCodec.parse(ShellConfigCodec.serialize(on));
        assertFalse(round.fellBackToDefault(), round.reason());
        assertTrue(round.config().mouseSwapButtons());
        // A pre-#162 v1 document (field absent) still loads: the lenient
        // parse defaults it to false — additive compat, no migration.
        JsonObject doc = JsonParser.parseString(ShellConfigCodec.serialize(base))
                .getAsJsonObject();
        doc.getAsJsonObject("settings").remove("mouseSwapButtons");
        ShellConfigCodec.Result legacy = ShellConfigCodec.parse(doc.toString());
        assertFalse(legacy.fellBackToDefault(), legacy.reason());
        assertFalse(legacy.config().mouseSwapButtons());
    }

    @Test
    void quickMenuModeIsAdditiveAndLegacyDocsStayLenient() {
        ShellConfig base = ShellConfig.defaults();
        assertEquals(ShellConfig.QM_MODE_HOLD, base.quickMenuMode());
        // #164: the mode survives the codec round-trip — toggle included.
        ShellConfig toggled = base.withQuickMenuMode(ShellConfig.QM_MODE_TOGGLE);
        ShellConfigCodec.Result round =
                ShellConfigCodec.parse(ShellConfigCodec.serialize(toggled));
        assertFalse(round.fellBackToDefault(), round.reason());
        assertEquals(ShellConfig.QM_MODE_TOGGLE, round.config().quickMenuMode());
        // A pre-#164 v1 document (field absent) still loads: the lenient
        // parse defaults it to hold — additive compat, no migration.
        JsonObject doc = JsonParser.parseString(ShellConfigCodec.serialize(base))
                .getAsJsonObject();
        doc.getAsJsonObject("settings").remove("quickMenuMode");
        ShellConfigCodec.Result legacy = ShellConfigCodec.parse(doc.toString());
        assertFalse(legacy.fellBackToDefault(), legacy.reason());
        assertEquals(ShellConfig.QM_MODE_HOLD, legacy.config().quickMenuMode());
    }

    @Test
    void editorAutoCreativeIsAdditiveAndLegacyDocsStayLenient() {
        ShellConfig base = ShellConfig.defaults();
        assertFalse(base.editorAutoCreative());
        // The flag survives the codec round-trip.
        ShellConfig on = base.withEditorAutoCreative(true);
        assertTrue(on.editorAutoCreative());
        ShellConfigCodec.Result round =
                ShellConfigCodec.parse(ShellConfigCodec.serialize(on));
        assertFalse(round.fellBackToDefault(), round.reason());
        assertTrue(round.config().editorAutoCreative());
        // A pre-rename v1 document (field absent) still loads: the
        // lenient parse defaults it to false — additive compat, no
        // migration.
        JsonObject doc = JsonParser.parseString(ShellConfigCodec.serialize(base))
                .getAsJsonObject();
        doc.getAsJsonObject("settings").remove("editorAutoCreative");
        ShellConfigCodec.Result legacy = ShellConfigCodec.parse(doc.toString());
        assertFalse(legacy.fellBackToDefault(), legacy.reason());
        assertFalse(legacy.config().editorAutoCreative());
    }

}
