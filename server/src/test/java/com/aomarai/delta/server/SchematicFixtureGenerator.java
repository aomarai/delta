/*
 * Copyright (c) 2026 The delta authors. All rights reserved.
 * SPDX-License-Identifier: MIT
 */
package com.aomarai.delta.server;

import com.aomarai.delta.core.BlockDescriptor;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import org.junit.jupiter.api.Test;

/**
 * Script-generated fixtures for the adapter tests (#137; draft :1067-1068:
 * "small, script-generated where possible (license-safe), version-controlled
 * in-repo; include modded (synthetic-registry) block entities").
 *
 * <p>The generator writes {@code server/src/test/resources/schematics/}
 * only when a file is missing, or on {@code -Ddelta.regen.fixtures=true};
 * committed fixtures stay byte-frozen. The modded block entity is the
 * synthetic-registry container (#124/#127 shape: int {@code charge},
 * string {@code label}) — adapters treat it as pure data, so no registry
 * and no dev gate is involved at any point.
 *
 * <p>The builders double as the handcraft helpers for the adapter tests'
 * hostile-input cases.
 */
final class SchematicFixtureGenerator {

    static final Path DIR = Path.of("src/test/resources/schematics");
    static final String SPONGE_NAME = "delta-blueprint.schem";
    static final String STRUCTURE_NAME = "delta-structure.nbt";

    /** 2025-01-01T00:00:00Z — a fixed, honest fixture timestamp. */
    static final long FIXTURE_DATE = 1735689600000L;
    static final String FIXTURE_AUTHOR = "delta-fixture";
    static final int FIXTURE_DATA_VERSION = 3465;

    static final BlockDescriptor STONE = BlockDescriptor.of("minecraft:stone");
    static final BlockDescriptor WHEAT = BlockDescriptor.of("minecraft:wheat", "age", "3");
    static final BlockDescriptor CONTAINER = BlockDescriptor.of("delta:synthetic_container");
    static final BlockDescriptor AIR = BlockDescriptor.of("minecraft:air");

    @Test
    void writeFixturesWhenMissing() throws IOException {
        Files.createDirectories(DIR);
        boolean regen = Boolean.getBoolean("delta.regen.fixtures");
        Path sponge = DIR.resolve(SPONGE_NAME);
        if (regen || !Files.exists(sponge)) {
            Files.write(sponge, spongeFixture());
        }
        Path structure = DIR.resolve(STRUCTURE_NAME);
        if (regen || !Files.exists(structure)) {
            Files.write(structure, structureFixture());
        }
    }

    /** The canonical 4×3×2 sponge fixture (offset 100,-60,200, one BE cell). */
    static byte[] spongeFixture() throws IOException {
        // Cell layout, file index x + z*W + y*W*L; y0 first, z then x:
        //   y0z0: stone, wheat, air, air   y0z1: air x4
        //   y1z0: air x4                   y1z1: air, air, CONTAINER, air
        //   y2z0: air x4                   y2z1: air, air, air, stone
        Map<String, Integer> palette = Map.of(
                "minecraft:stone", 0,
                "minecraft:wheat[age=3]", 1,
                "minecraft:air", 2,
                "delta:synthetic_container", 3);
        byte[] data = varints(
                0, 1, 2, 2,
                2, 2, 2, 2,
                2, 2, 2, 2,
                2, 2, 3, 2,
                2, 2, 2, 2,
                2, 2, 2, 0);
        List<CompoundTag> tileEntities = List.of(
                tileEntity(2, 1, 1, "delta:synthetic_container", containerBlob()));
        return spongeFile(3, 4, 3, 2, new int[] {100, -60, 200}, palette, data, tileEntities,
                FIXTURE_AUTHOR, FIXTURE_DATE, List.of("delta"), false);
    }

    /** The canonical 3×3×3 structure fixture (three cells, one BE cell). */
    static byte[] structureFixture() throws IOException {
        List<CompoundTag> palette = List.of(
                SchematicSupport.blockStateTag(STONE),
                SchematicSupport.blockStateTag(WHEAT),
                SchematicSupport.blockStateTag(CONTAINER));
        List<CompoundTag> blocks = List.of(
                blockEntry(0, 0, 0, 0, null),
                blockEntry(1, 0, 2, 1, null),
                blockEntry(2, 2, 2, 2, containerBlob()));
        return structureFile(new int[] {3, 3, 3}, palette, blocks, false, false, false);
    }

    // --- builders (shared with the adapter tests) --------------------------

    static byte[] spongeFile(int version, int width, int height, int length, int[] offset,
            Map<String, Integer> palette, byte[] data, List<CompoundTag> tileEntities,
            String author, long date, List<String> requiredMods, boolean addEntities)
            throws IOException {
        CompoundTag root = new CompoundTag();
        root.putInt("Version", version);
        root.putInt("DataVersion", FIXTURE_DATA_VERSION);
        CompoundTag metadata = new CompoundTag();
        metadata.putString("Author", author);
        metadata.putLong("Date", date);
        ListTag mods = new ListTag();
        for (String mod : requiredMods) {
            mods.add(StringTag.valueOf(mod));
        }
        metadata.put("RequiredMods", mods);
        root.put("Metadata", metadata);
        root.putShort("Width", (short) width);
        root.putShort("Height", (short) height);
        root.putShort("Length", (short) length);
        if (offset != null) {
            ListTag offsetTag = new ListTag();
            offsetTag.add(IntTag.valueOf(offset[0]));
            offsetTag.add(IntTag.valueOf(offset[1]));
            offsetTag.add(IntTag.valueOf(offset[2]));
            root.put("Offset", offsetTag);
        }
        CompoundTag blocks = new CompoundTag();
        CompoundTag paletteTag = new CompoundTag();
        // Sorted key order: regeneration is byte-reproducible (§21.12).
        List<String> paletteKeys = new java.util.ArrayList<>(palette.keySet());
        java.util.Collections.sort(paletteKeys);
        for (String key : paletteKeys) {
            paletteTag.putInt(key, palette.get(key));
        }
        blocks.put("Palette", paletteTag);
        blocks.putByteArray("Data", data);
        root.put("Blocks", blocks);
        if (!tileEntities.isEmpty()) {
            ListTag tag = new ListTag();
            tag.addAll(tileEntities);
            root.put("TileEntities", tag);
        }
        if (addEntities) {
            ListTag entities = new ListTag();
            entities.add(new CompoundTag());
            root.put("Entities", entities);
        }
        return compressed(root);
    }

    static byte[] structureFile(int[] size, List<CompoundTag> palette, List<CompoundTag> blocks,
            boolean addEntities, boolean addMultiPalette, boolean omitSize) throws IOException {
        CompoundTag root = new CompoundTag();
        root.putInt("DataVersion", FIXTURE_DATA_VERSION);
        if (!omitSize) {
            ListTag sizeTag = new ListTag();
            sizeTag.add(IntTag.valueOf(size[0]));
            sizeTag.add(IntTag.valueOf(size[1]));
            sizeTag.add(IntTag.valueOf(size[2]));
            root.put("size", sizeTag);
        }
        ListTag paletteTag = new ListTag();
        paletteTag.addAll(palette);
        if (addMultiPalette) {
            CompoundTag region = new CompoundTag();
            ListTag pos = new ListTag();
            pos.add(IntTag.valueOf(0));
            pos.add(IntTag.valueOf(0));
            pos.add(IntTag.valueOf(0));
            region.put("pos", pos);
            region.put("blocks", paletteTag);
            ListTag palettes = new ListTag();
            palettes.add(region);
            root.put("palettes", palettes);
        } else {
            root.put("palette", paletteTag);
        }
        ListTag blocksTag = new ListTag();
        blocksTag.addAll(blocks);
        root.put("blocks", blocksTag);
        if (addEntities) {
            ListTag entities = new ListTag();
            entities.add(new CompoundTag());
            root.put("entities", entities);
        }
        return compressed(root);
    }

    /** Unsigned LEB128 — the sponge v3 palette-data encoding. */
    static byte[] varints(int... values) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int value : values) {
            int v = value;
            while (true) {
                int b = v & 0x7F;
                v >>>= 7;
                if (v == 0) {
                    out.write(b);
                    break;
                }
                out.write(b | 0x80);
            }
        }
        return out.toByteArray();
    }

    static CompoundTag tileEntity(int lx, int ly, int lz, String id, CompoundTag data) {
        ListTag pos = new ListTag();
        pos.add(IntTag.valueOf(lx));
        pos.add(IntTag.valueOf(ly));
        pos.add(IntTag.valueOf(lz));
        CompoundTag tag = new CompoundTag();
        tag.put("Pos", pos);
        tag.putString("Id", id);
        tag.put("Data", data);
        return tag;
    }

    static CompoundTag blockEntry(int lx, int ly, int lz, int state, CompoundTag nbt) {
        ListTag pos = new ListTag();
        pos.add(IntTag.valueOf(lx));
        pos.add(IntTag.valueOf(ly));
        pos.add(IntTag.valueOf(lz));
        CompoundTag tag = new CompoundTag();
        tag.put("pos", pos);
        tag.putInt("state", state);
        if (nbt != null) {
            tag.put("nbt", nbt);
        }
        return tag;
    }

    /** The synthetic-registry container blob shape (#124/#127): charge + label. */
    static CompoundTag containerBlob() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("charge", 7);
        tag.putString("label", "delta");
        return tag;
    }

    private static byte[] compressed(CompoundTag root) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(root, out);
        return out.toByteArray();
    }
}
