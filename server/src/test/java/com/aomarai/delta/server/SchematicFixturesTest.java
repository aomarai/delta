/*
 * Copyright (c) 2026 The delta authors. All rights reserved.
 * SPDX-License-Identifier: MIT
 */
package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.server.ClipboardStore.Clipboard;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

/**
 * The committed fixtures (#137 acceptance: version-controlled, script
 * generated, including a modded block entity) must import as advertised
 * and survive the export → re-import round-trip. Files come from
 * {@link SchematicFixtureGenerator}; regeneration is explicit
 * ({@code -Ddelta.regen.fixtures=true}), so committed bytes stay frozen.
 */
class SchematicFixturesTest {

    private static SpongeSchematicAdapter spongeAdapter() {
        return new SpongeSchematicAdapter(() -> 16L * 1024 * 1024, () -> 64L,
                () -> 1024 * 1024);
    }

    private static StructureFileAdapter structureAdapter() {
        return new StructureFileAdapter(() -> 16L * 1024 * 1024, () -> 64L,
                () -> 1024 * 1024);
    }

    @Test
    void committedSpongeFixtureImportsAndRoundTrips() throws Exception {
        byte[] file = Files.readAllBytes(SchematicFixtureGenerator.DIR
                .resolve(SchematicFixtureGenerator.SPONGE_NAME));
        Clipboard clip = spongeAdapter().importSchematic(file, "minecraft:overworld");

        assertEquals(100, clip.originX());
        assertEquals(-60, clip.originY());
        assertEquals(200, clip.originZ());
        assertEquals(SchematicFixtureGenerator.FIXTURE_AUTHOR, clip.author());
        assertEquals(SchematicFixtureGenerator.FIXTURE_DATE, clip.createdMillis());
        assertEquals(List.of("delta"), clip.referencedMods());
        CompoundTag blob = clip.blockEntities().get(new BlockPos(102, -59, 201));
        assertNotNull(blob, "the synthetic container BE is at its world cell");
        assertEquals(7, blob.getIntOr("charge", -1));
        assertEquals("delta", blob.getStringOr("label", ""));

        byte[] exported = spongeAdapter().exportSchematic(clip, "delta-blueprint",
                SchematicFixtureGenerator.FIXTURE_DATA_VERSION);
        Clipboard reimported = spongeAdapter().importSchematic(exported, "minecraft:overworld");
        assertArrayEquals(clip.patch().serialize(), reimported.patch().serialize());
        assertEquals(clip.blockEntities(), reimported.blockEntities());
        assertEquals(clip.author(), reimported.author());
        assertEquals(clip.createdMillis(), reimported.createdMillis());
    }

    @Test
    void committedStructureFixtureImportsAndRoundTrips() throws Exception {
        byte[] file = Files.readAllBytes(SchematicFixtureGenerator.DIR
                .resolve(SchematicFixtureGenerator.STRUCTURE_NAME));
        Clipboard clip = structureAdapter().importStructure(file, "minecraft:overworld");

        assertEquals(0, clip.originX());
        assertEquals(0, clip.originY());
        assertEquals(0, clip.originZ());
        assertEquals(List.of("delta"), clip.referencedMods());
        assertEquals(1, clip.patch().sections().size()); // 3×3×3 fits one section
        CompoundTag blob = clip.blockEntities().get(new BlockPos(2, 2, 2));
        assertNotNull(blob, "the synthetic container BE is at its stored cell");
        assertEquals(7, blob.getIntOr("charge", -1));
        assertEquals("delta", blob.getStringOr("label", ""));

        byte[] exported = structureAdapter().exportStructure(clip,
                SchematicFixtureGenerator.FIXTURE_DATA_VERSION);
        Clipboard reimported = structureAdapter().importStructure(exported,
                "minecraft:overworld");
        // Fixture cells start at (0,0,0): export normalization is identity.
        assertArrayEquals(clip.patch().serialize(), reimported.patch().serialize());
        assertEquals(clip.blockEntities(), reimported.blockEntities());
    }

    @Test
    void fixtureDirectoryIsTheTestResourceRoot() {
        // Guard the contract: fixtures live under the module's test resources
        // so the committed bytes (not a fresh generation) are what CI runs.
        Path dir = Path.of("src/test/resources/schematics");
        assertTrue(Files.isDirectory(dir), "fixtures directory missing: " + dir.toAbsolutePath());
        assertTrue(Files.isRegularFile(dir.resolve(SchematicFixtureGenerator.SPONGE_NAME)));
        assertTrue(Files.isRegularFile(dir.resolve(SchematicFixtureGenerator.STRUCTURE_NAME)));
    }
}
