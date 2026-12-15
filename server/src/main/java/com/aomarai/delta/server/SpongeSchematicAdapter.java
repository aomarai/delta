/*
 * Copyright (c) 2026 The delta authors. All rights reserved.
 * SPDX-License-Identifier: MIT
 */
package com.aomarai.delta.server;

import com.aomarai.delta.DeltaConfig;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.BlockReference;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

/**
 * Import/export adapter for the sponge schematic format, v3 (§20.7
 * :1783-1786: "import and export adapters for community formats … verify
 * current format specifications, and treat licensing and format-version
 * differences carefully").
 *
 * <p>File shape (verified against the format spec and the {@code NbtIo}
 * primitives; no registry access anywhere, so a bare JVM round-trips):
 * gzip-compressed NBT whose root compound carries {@code Version:int} (3),
 * {@code DataVersion:int}, {@code Metadata} ({@code Name}/{@code Author}/
 * {@code Date}/{@code RequiredMods}), {@code Width}/{@code Height}/
 * {@code Length} (unsigned shorts), {@code Offset} (3 ints, default
 * 0,0,0), and {@code Blocks{Palette,Data}} — the palette maps canonical
 * blockstate text to palette indices, {@code Data} is an unsigned-varint
 * byte array of per-cell indices at {@code x + z*Width + y*Width*Length}.
 * {@code TileEntities} entries ({@code Pos} schematic-relative, {@code Id},
 * nested {@code Data} compound) ride as block-entity blobs exactly like the
 * capture pipeline (§4.5 order, #124); a non-empty {@code Entities} list is
 * a typed rejection because entity editing is out of scope (#137, design
 * :377-378).
 *
 * <p>Limits are the upload path's, per the #137 acceptance list ("enforcing
 * all the same limits"): the decompressed cap is this file's NbtAccounter
 * quota, the palette bound is core {@link Patch#MAX_DESCRIPTORS} (enforced
 * by {@link Patch}'s constructor as well), entity/blob bounds are the
 * {@code schematic_max_*} config keys, and string lengths mirror §20.7.
 * Export refuses what import would refuse: the varint data is at least one
 * byte per cell, so the volume is bounded by the decompressed cap.
 *
 * <p>{@code DataVersion} is a caller-supplied export parameter on purpose:
 * {@code SharedConstants} bootstraps the mod loader and fails on a bare JVM
 * (observed), so the adapter never touches it; production callers pass the
 * game version, tests pass a fixed literal. Mod versions do not exist in
 * the format — a re-import resolves them live like any fresh import.
 */
final class SpongeSchematicAdapter {

    /** The only format version this adapter reads and writes (§20.7 version discipline). */
    static final int FORMAT_VERSION = 3;

    static final SpongeSchematicAdapter INSTANCE = new SpongeSchematicAdapter(
            DeltaConfig.UPLOAD_DECOMPRESSED_BYTES::get,
            DeltaConfig.SCHEMATIC_MAX_BLOCK_ENTITIES::get,
            DeltaConfig.SCHEMATIC_MAX_BLOB_BYTES::get);

    private final LongSupplier decompressedCapBytes;
    private final LongSupplier blockEntitiesCap;
    private final LongSupplier blobBytesCap;

    SpongeSchematicAdapter(LongSupplier decompressedCapBytes, LongSupplier blockEntitiesCap,
            LongSupplier blobBytesCap) {
        this.decompressedCapBytes = decompressedCapBytes;
        this.blockEntitiesCap = blockEntitiesCap;
        this.blobBytesCap = blobBytesCap;
    }

    /** A TileEntities entry, schematic-local and Id-carrying until decode checks it. */
    private record TileEntity(String id, CompoundTag data) {
    }

    /** Export output: the varint data plus the TileEntities list. */
    private record Exported(byte[] data, ListTag tileEntities) {
    }

    /**
     * Parses a sponge v3 schematic file into the §20.7 internal record. The
     * dimension is the caller's (schematic files carry none). {@code
     * Metadata} contributes author + creation date; {@code Metadata.Name}
     * and {@code RequiredMods} are informational — the internal record
     * derives referenced mods from the descriptor table, same as capture
     * (#135) and upload (#136).
     */
    ClipboardStore.Clipboard importSchematic(byte[] gzipped, String dimension)
            throws DeltaException {
        CompoundTag root = SchematicSupport.readRoot(gzipped, decompressedCapBytes.getAsLong());
        int version = root.getIntOr("Version", -1);
        if (version != FORMAT_VERSION) {
            throw new DeltaException(ErrorCode.E_VERSION,
                    "schematic format version " + version
                            + "; this adapter speaks v3 (§20.7 format-version discipline)");
        }
        // Width/Height/Length are unsigned shorts in the file; NBT stores a
        // signed short, so mask to recover the 0..65535 range.
        int width = root.getShortOr("Width", (short) 0) & 0xFFFF;
        int height = root.getShortOr("Height", (short) 0) & 0xFFFF;
        int length = root.getShortOr("Length", (short) 0) & 0xFFFF;
        if (width <= 0 || height <= 0 || length <= 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "schematic has an empty dimension");
        }
        long volume = (long) width * height * length;
        long decompressedCap = decompressedCapBytes.getAsLong();
        if (volume > decompressedCap) {
            // One varint byte per cell at minimum: a file claiming more cells
            // than the decompressed cap cannot have been parsed under it (§20.6).
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "schematic volume " + volume + " exceeds the " + decompressedCap
                            + "-byte decompressed cap (§20.6/§20.7)");
        }
        int[] offset = readOffset(root);
        checkCoordinateSpace((long) offset[0] + width - 1, (long) offset[1] + height - 1,
                (long) offset[2] + length - 1);

        CompoundTag blocks = root.getCompound("Blocks").orElse(null);
        if (blocks == null) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "schematic has no Blocks compound");
        }
        CompoundTag palette = blocks.getCompound("Palette").orElse(null);
        if (palette == null) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "schematic has no Blocks.Palette");
        }
        BlockDescriptor[] paletteEntries = readPalette(palette);
        byte[] data = blocks.getByteArray("Data").orElse(null);
        if (data == null) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "schematic has no Blocks.Data");
        }
        ListTag entities = root.getListOrEmpty("Entities");
        if (!entities.isEmpty()) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "schematic carries " + entities.size()
                            + " entity entries; entity content is out of scope for blueprints"
                            + " (#137, design :377-378)");
        }
        Map<Long, TileEntity> localBlobs = readTileEntities(root, width, height, length);

        Patch patch = decodePatch(data, paletteEntries, width, height, length, offset, localBlobs);
        List<String> mods = ClipboardArtifact.referencedModsOf(patch.descriptorTable());
        CompoundTag metadata = root.getCompoundOrEmpty("Metadata");
        String author = SchematicSupport.checkedString(metadata.getStringOr("Author", ""),
                "author");
        long created = metadata.getLongOr("Date", 0L);
        return new ClipboardStore.Clipboard(patch, offset[0], offset[1], offset[2], dimension,
                created, author, ClipboardStore.DATA_VERSION, mods,
                ClipboardMetadata.resolveVersions(mods), toWorldBlobs(localBlobs, offset));
    }

    /**
     * Serializes the internal record as a sponge v3 schematic file. The
     * name is the caller's (server-assigned at save time, §20.7);
     * {@code dataVersion} is the game data version, caller-supplied (class
     * javadoc). Offsets, author, date, and mod names round-trip. KEEP cells
     * (air-excluded captures, §19.8) export as explicit air: a schematic
     * file is a full box and paste-elsewhere semantics are replace-the-box
     * (WorldEdit convention).
     */
    byte[] exportSchematic(ClipboardStore.Clipboard clip, String name, int dataVersion)
            throws DeltaException {
        ClipboardTransforms.Bounds bounds = ClipboardTransforms.scan(clip.patch())
                .orElseThrow(() -> new DeltaException(ErrorCode.E_MALFORMED,
                        "an empty patch has nothing to export as a schematic"));
        if (bounds.minX() < clip.originX() || bounds.minY() < clip.originY()
                || bounds.minZ() < clip.originZ()) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "patch cells precede the clipboard origin; the sponge box cannot express it");
        }
        long spanX = bounds.maxX() - clip.originX() + 1;
        long spanY = bounds.maxY() - clip.originY() + 1;
        long spanZ = bounds.maxZ() - clip.originZ() + 1;
        checkDimensionCap(spanX, spanY, spanZ);
        // §20.1: the box must stay inside int world coordinates for re-import.
        checkCoordinateSpace(bounds.maxX(), bounds.maxY(), bounds.maxZ());
        int width = (int) spanX;
        int height = (int) spanY;
        int length = (int) spanZ;
        long volume = spanX * spanY * spanZ;
        long decompressedCap = decompressedCapBytes.getAsLong();
        if (volume > decompressedCap) {
            // Export refuses what import would refuse: the varint data is at
            // least one byte per cell (§20.6 same-bounds discipline).
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "schematic volume " + volume + " exceeds the " + decompressedCap
                            + "-byte decompressed cap (§20.6/§20.7)");
        }
        SchematicSupport.checkedString(name, "name");
        String author = clip.author() == null ? "" : clip.author();
        SchematicSupport.checkedString(author, "author");

        // Palette: every descriptor in the table, canonical text, sorted for
        // byte-stable fixtures (§21.12 determinism), plus explicit air for
        // the box's gaps.
        List<String> paletteTexts = new ArrayList<>(clip.patch().descriptorTable().length + 1);
        for (BlockDescriptor descriptor : clip.patch().descriptorTable()) {
            paletteTexts.add(new BlockReference.Exact(descriptor).serialize());
        }
        String airText = "minecraft:air";
        if (!paletteTexts.contains(airText)) {
            paletteTexts.add(airText);
        }
        Collections.sort(paletteTexts);
        Map<String, Integer> paletteIndex = new HashMap<>();
        for (int i = 0; i < paletteTexts.size(); i++) {
            paletteIndex.put(paletteTexts.get(i), i);
        }
        int airIndex = paletteIndex.get(airText);
        // Per-cell palette resolution without inner-loop allocation (L74):
        // descriptor-table ref → palette index, precomputed once.
        int[] refToPaletteIndex = new int[clip.patch().descriptorTable().length];
        for (int ref = 0; ref < refToPaletteIndex.length; ref++) {
            String text = new BlockReference.Exact(clip.patch().descriptorTable()[ref])
                    .serialize();
            Integer index = paletteIndex.get(text);
            if (index == null) {
                throw new DeltaException(ErrorCode.E_INTERNAL,
                        "descriptor " + text + " missing from the exported palette");
            }
            refToPaletteIndex[ref] = index;
        }

        Map<Long, CompoundTag> blobsLocal = localizeBlobs(clip, clip.blockEntities(), width,
                height, length);
        long countCap = blockEntitiesCap.getAsLong();
        if (blobsLocal.size() > countCap) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "schematic carries " + blobsLocal.size() + " block entities, cap is "
                            + countCap + " (§20.7)");
        }
        long sizeCap = blobBytesCap.getAsLong();
        for (CompoundTag blob : blobsLocal.values()) {
            if (blob.sizeInBytes() > sizeCap) {
                throw new DeltaException(ErrorCode.E_TOO_LARGE,
                        "a block entity is " + blob.sizeInBytes() + " bytes, cap is " + sizeCap
                                + " (§20.7)");
            }
        }

        Exported exported = encode(clip, width, height, length, refToPaletteIndex, airIndex,
                blobsLocal);
        ListTag tileEntities = exported.tileEntities();

        CompoundTag root = new CompoundTag();
        root.putInt("Version", FORMAT_VERSION);
        root.putInt("DataVersion", dataVersion);
        CompoundTag metadata = new CompoundTag();
        metadata.putString("Name", name);
        metadata.putString("Author", author);
        metadata.putLong("Date", clip.createdMillis());
        List<String> mods = clip.referencedMods();
        if (mods.size() > SchematicSupport.MAX_FILE_LIST_LENGTH) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "schematic carries " + mods.size() + " referenced mods, cap is "
                            + SchematicSupport.MAX_FILE_LIST_LENGTH + " (§20.7)");
        }
        ListTag requiredMods = new ListTag();
        for (String mod : mods) {
            SchematicSupport.checkedString(mod, "referenced mod");
            requiredMods.add(StringTag.valueOf(mod));
        }
        metadata.put("RequiredMods", requiredMods);
        root.put("Metadata", metadata);
        root.putShort("Width", (short) width);
        root.putShort("Height", (short) height);
        root.putShort("Length", (short) length);
        ListTag offsetTag = new ListTag();
        offsetTag.add(IntTag.valueOf(clip.originX()));
        offsetTag.add(IntTag.valueOf(clip.originY()));
        offsetTag.add(IntTag.valueOf(clip.originZ()));
        root.put("Offset", offsetTag);
        CompoundTag blocks = new CompoundTag();
        CompoundTag paletteTag = new CompoundTag();
        for (int i = 0; i < paletteTexts.size(); i++) {
            paletteTag.putInt(paletteTexts.get(i), i);
        }
        blocks.put("Palette", paletteTag);
        blocks.putByteArray("Data", exported.data());
        root.put("Blocks", blocks);
        if (!tileEntities.isEmpty()) {
            root.put("TileEntities", tileEntities);
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            NbtIo.writeCompressed(root, out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new DeltaException(ErrorCode.E_INTERNAL, "schematic serialization failed: " + e);
        }
    }

    // --- import internals -------------------------------------------------

    /** Offset accepts the int-array shape and the ListTag shape (tools vary). */
    private static int[] readOffset(CompoundTag root) throws DeltaException {
        if (!root.contains("Offset")) {
            return new int[] {0, 0, 0}; // spec default
        }
        return SchematicSupport.readPosTriple(root, "Offset");
    }

    /** §20.1 coordinate space: the far corner must stay inside int world coordinates. */
    private static void checkCoordinateSpace(long farX, long farY, long farZ) throws DeltaException {
        if (farX > Integer.MAX_VALUE || farY > Integer.MAX_VALUE || farZ > Integer.MAX_VALUE) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "schematic origin + dimensions leave the game coordinate space (§20.1)");
        }
    }

    private static void checkDimensionCap(long spanX, long spanY, long spanZ) throws DeltaException {
        if (spanX > SchematicSupport.MAX_FILE_DIMENSION
                || spanY > SchematicSupport.MAX_FILE_DIMENSION
                || spanZ > SchematicSupport.MAX_FILE_DIMENSION) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "schematic dimension exceeds the unsigned-short ceiling "
                            + SchematicSupport.MAX_FILE_DIMENSION + " (§20.7)");
        }
    }

    /** Palette text → descriptor at its declared index; dense, duplicate-free, capped. */
    private static BlockDescriptor[] readPalette(CompoundTag palette) throws DeltaException {
        if (palette.size() > Patch.MAX_DESCRIPTORS) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "schematic palette of " + palette.size() + " exceeds the descriptor cap "
                            + Patch.MAX_DESCRIPTORS + " (§20.7)");
        }
        BlockDescriptor[] entries = new BlockDescriptor[palette.size()];
        for (Map.Entry<String, Tag> entry : palette.entrySet()) {
            int index = palette.getIntOr(entry.getKey(), -1);
            if (index < 0 || index >= entries.length) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "palette entry " + entry.getKey() + " declares index " + index
                                + " outside the palette");
            }
            if (entries[index] != null) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "palette index " + index + " is declared twice");
            }
            entries[index] = SchematicSupport.descriptorOfText(entry.getKey());
        }
        return entries;
    }

    /**
     * TileEntities → schematic-local keyed blobs (§4.5 blobs ride as data).
     * Pos is schematic-relative per the format; out-of-volume, missing-Data,
     * duplicate positions, and over-cap entries are typed rejections. The
     * Id cross-check runs in the decode pass, where every cell's descriptor
     * is resolved anyway.
     */
    private Map<Long, TileEntity> readTileEntities(CompoundTag root, int width, int height,
            int length) throws DeltaException {
        ListTag tileEntities = root.getListOrEmpty("TileEntities");
        Map<Long, TileEntity> blobs = new LinkedHashMap<>();
        long countCap = blockEntitiesCap.getAsLong();
        long sizeCap = blobBytesCap.getAsLong();
        for (int i = 0; i < tileEntities.size(); i++) {
            CompoundTag entry = tileEntities.getCompoundOrEmpty(i);
            int[] pos = SchematicSupport.readPosTriple(entry, "Pos");
            int lx = pos[0];
            int ly = pos[1];
            int lz = pos[2];
            if (lx < 0 || lx >= width || ly < 0 || ly >= height || lz < 0 || lz >= length) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "TileEntities entry " + i + " sits at (" + lx + ", " + ly + ", " + lz
                                + "), outside the " + width + "x" + height + "x" + length
                                + " volume");
            }
            CompoundTag data = entry.getCompound("Data").orElse(null);
            if (data == null) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "TileEntities entry " + i + " has no nested Data compound");
            }
            if (blobs.size() >= countCap) {
                throw new DeltaException(ErrorCode.E_TOO_LARGE,
                        "schematic carries more than " + countCap + " tile entities (§20.7)");
            }
            if (data.sizeInBytes() > sizeCap) {
                throw new DeltaException(ErrorCode.E_TOO_LARGE,
                        "tile entity at (" + lx + ", " + ly + ", " + lz + ") is "
                                + data.sizeInBytes() + " bytes, cap is " + sizeCap + " (§20.7)");
            }
            String id = entry.getStringOr("Id", "");
            SchematicSupport.checkedString(id, "tile entity Id");
            if (id.isEmpty()) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "TileEntities entry " + i + " has no Id");
            }
            long key = SchematicSupport.packLocal(lx, ly, lz);
            if (blobs.putIfAbsent(key, new TileEntity(id, data)) != null) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "duplicate TileEntities position (" + lx + ", " + ly + ", " + lz + ")");
            }
        }
        return blobs;
    }

    /**
     * Decodes the varint data into a Patch in one pass. Cell order (y, z, x)
     * matches both the file index formula {@code x + z*Width + y*Width*
     * Length} and Patch's required section order (y, z, x), so the varints
     * decode strictly sequentially. Every cell in the box carries an
     * explicit index — air included (full-box semantics); cells of a
     * partial edge section outside the box stay KEEP. Tile-entity Ids are
     * cross-checked against the resolved cell descriptor in the same pass.
     */
    private Patch decodePatch(byte[] data, BlockDescriptor[] paletteEntries, int width,
            int height, int length, int[] offset, Map<Long, TileEntity> localBlobs)
            throws DeltaException {
        int paletteSize = paletteEntries.length;
        List<BlockDescriptor> descriptors = new ArrayList<>();
        Map<BlockDescriptor, Integer> table = new HashMap<>();
        List<SectionDelta> sections = new ArrayList<>();
        int[] cursor = {0};
        int syMin = Math.floorDiv(offset[1], 16);
        int syMax = Math.floorDiv(offset[1] + height - 1, 16);
        int szMin = Math.floorDiv(offset[2], 16);
        int szMax = Math.floorDiv(offset[2] + length - 1, 16);
        int sxMin = Math.floorDiv(offset[0], 16);
        int sxMax = Math.floorDiv(offset[0] + width - 1, 16);
        for (int sy = syMin; sy <= syMax; sy++) {
            long wy0 = Math.max(offset[1], (long) sy << 4);
            long wy1 = Math.min((long) offset[1] + height - 1, ((long) sy + 1 << 4) - 1);
            for (int sz = szMin; sz <= szMax; sz++) {
                long wz0 = Math.max(offset[2], (long) sz << 4);
                long wz1 = Math.min((long) offset[2] + length - 1, ((long) sz + 1 << 4) - 1);
                for (int sx = sxMin; sx <= sxMax; sx++) {
                    long wx0 = Math.max(offset[0], (long) sx << 4);
                    long wx1 = Math.min((long) offset[0] + width - 1, ((long) sx + 1 << 4) - 1);
                    int[] refs = new int[SectionDelta.SECTION_VOLUME];
                    Arrays.fill(refs, -1);
                    for (long wy = wy0; wy <= wy1; wy++) {
                        int y = (int) (wy - offset[1]);
                        for (long wz = wz0; wz <= wz1; wz++) {
                            int z = (int) (wz - offset[2]);
                            for (long wx = wx0; wx <= wx1; wx++) {
                                int x = (int) (wx - offset[0]);
                                int index = SchematicSupport.readVarint(data, cursor);
                                if (index >= paletteSize) {
                                    throw new DeltaException(ErrorCode.E_MALFORMED,
                                            "cell data references palette entry " + index
                                                    + " outside the palette of " + paletteSize);
                                }
                                BlockDescriptor descriptor = paletteEntries[index];
                                if (descriptor == null) {
                                    throw new DeltaException(ErrorCode.E_MALFORMED,
                                            "palette entry " + index + " is declared but empty");
                                }
                                if (!localBlobs.isEmpty()) {
                                    TileEntity blob = localBlobs.get(
                                            SchematicSupport.packLocal(x, y, z));
                                    if (blob != null && !blob.id().equals(descriptor.name())) {
                                        throw new DeltaException(ErrorCode.E_MALFORMED,
                                                "tile entity at (" + x + ", " + y + ", " + z
                                                        + ") declares Id " + blob.id()
                                                        + " but the cell is " + descriptor.name());
                                    }
                                }
                                Integer ref = table.get(descriptor);
                                if (ref == null) {
                                    ref = descriptors.size();
                                    table.put(descriptor, ref);
                                    descriptors.add(descriptor);
                                }
                                refs[((int) (wy - ((long) sy << 4)) << 8)
                                        | ((int) (wz - ((long) sz << 4)) << 4)
                                        | (int) (wx - ((long) sx << 4))] = ref;
                            }
                        }
                    }
                    sections.add(SectionDelta.fromDescriptorRefs(sx, sy, sz, refs));
                }
            }
        }
        if (cursor[0] != data.length) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "Blocks.Data carries " + (data.length - cursor[0])
                            + " trailing bytes past the declared volume");
        }
        return Patch.of(descriptors.toArray(new BlockDescriptor[0]), sections);
    }

    private static Map<BlockPos, CompoundTag> toWorldBlobs(Map<Long, TileEntity> localBlobs,
            int[] offset) {
        if (localBlobs.isEmpty()) {
            return Map.of();
        }
        Map<BlockPos, CompoundTag> blobs = new LinkedHashMap<>();
        for (Map.Entry<Long, TileEntity> entry : localBlobs.entrySet()) {
            long key = entry.getKey();
            blobs.put(new BlockPos(SchematicSupport.unpackX(key) + offset[0],
                    SchematicSupport.unpackY(key) + offset[1],
                    SchematicSupport.unpackZ(key) + offset[2]), entry.getValue().data());
        }
        return blobs;
    }

    // --- export internals -------------------------------------------------

    /** World-keyed blobs → schematic-local keyed, box-bounded (no inner-loop allocation). */
    private static Map<Long, CompoundTag> localizeBlobs(ClipboardStore.Clipboard clip,
            Map<BlockPos, CompoundTag> blobs, int width, int height, int length)
            throws DeltaException {
        if (blobs.isEmpty()) {
            return Map.of();
        }
        Map<Long, CompoundTag> local = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, CompoundTag> blob : blobs.entrySet()) {
            BlockPos pos = blob.getKey();
            long lx = (long) pos.getX() - clip.originX();
            long ly = (long) pos.getY() - clip.originY();
            long lz = (long) pos.getZ() - clip.originZ();
            if (lx < 0 || lx >= width || ly < 0 || ly >= height || lz < 0 || lz >= length) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "block entity at " + pos.toShortString()
                                + " sits outside the exported box");
            }
            local.put(SchematicSupport.packLocal((int) lx, (int) ly, (int) lz), blob.getValue());
        }
        return local;
    }

    /**
     * One pass over the full export box in (y, z, x) order — the varint
     * order — producing the data bytes and the TileEntities list together.
     * The box starts at the clip origin (exported as Offset), so leading-air
     * margins inside the box become explicit air cells.
     */
    private Exported encode(ClipboardStore.Clipboard clip, int width, int height, int length,
            int[] refToPaletteIndex, int airIndex, Map<Long, CompoundTag> blobsLocal)
            throws DeltaException {
        List<SectionDelta> sections = clip.patch().sections();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ListTag tileEntities = new ListTag();
        Set<Long> consumedBlobKeys = blobsLocal.isEmpty() ? null : new HashSet<>();
        int sectionCursor = 0;
        long yEnd = (long) clip.originY() + height - 1;
        long zEnd = (long) clip.originZ() + length - 1;
        long xEnd = (long) clip.originX() + width - 1;
        for (long y = clip.originY(); y <= yEnd; y++) {
            for (long z = clip.originZ(); z <= zEnd; z++) {
                for (long x = clip.originX(); x <= xEnd; x++) {
                    int sx = (int) Math.floorDiv(x, 16);
                    int sy = (int) Math.floorDiv(y, 16);
                    int sz = (int) Math.floorDiv(z, 16);
                    // Sections are sorted (y, z, x); the box walks the same
                    // order, so one monotone cursor suffices (L74).
                    while (sectionCursor < sections.size()) {
                        SectionDelta section = sections.get(sectionCursor);
                        if (section.sectionY() < sy
                                || (section.sectionY() == sy && section.sectionZ() < sz)
                                || (section.sectionY() == sy && section.sectionZ() == sz
                                        && section.sectionX() < sx)) {
                            sectionCursor++;
                        } else {
                            break;
                        }
                    }
                    int descriptorRef = -1;
                    if (sectionCursor < sections.size()) {
                        SectionDelta section = sections.get(sectionCursor);
                        if (section.sectionY() == sy && section.sectionZ() == sz
                                && section.sectionX() == sx) {
                            int local = section.states()[(int) ((y - ((long) sy << 4)) << 8)
                                    | ((int) (z - ((long) sz << 4)) << 4)
                                    | (int) (x - ((long) sx << 4))];
                            if (local != SectionDelta.KEEP) {
                                descriptorRef = section.localToDescriptor()[local];
                            }
                        }
                    }
                    int fileIndex;
                    if (descriptorRef < 0) {
                        fileIndex = airIndex;
                    } else {
                        fileIndex = refToPaletteIndex[descriptorRef];
                    }
                    if (consumedBlobKeys != null) {
                        long blobKey = SchematicSupport.packLocal((int) (x - clip.originX()),
                                (int) (y - clip.originY()), (int) (z - clip.originZ()));
                        CompoundTag blob = blobsLocal.get(blobKey);
                        if (blob != null) {
                            if (descriptorRef < 0) {
                                throw new DeltaException(ErrorCode.E_MALFORMED,
                                        "block entity at " + worldOf(clip, blobKey)
                                                + " sits on an air cell of the exported box");
                            }
                            if (!consumedBlobKeys.add(blobKey)) {
                                throw new DeltaException(ErrorCode.E_MALFORMED,
                                        "duplicate block entity at " + worldOf(clip, blobKey));
                            }
                            ListTag posTag = new ListTag();
                            posTag.add(IntTag.valueOf((int) (x - clip.originX())));
                            posTag.add(IntTag.valueOf((int) (y - clip.originY())));
                            posTag.add(IntTag.valueOf((int) (z - clip.originZ())));
                            CompoundTag entry = new CompoundTag();
                            entry.put("Pos", posTag);
                            entry.putString("Id",
                                    clip.patch().descriptorTable()[descriptorRef].name());
                            entry.put("Data", blob);
                            tileEntities.add(entry);
                        }
                    }
                    SchematicSupport.writeVarint(fileIndex, out);
                }
            }
        }
        if (consumedBlobKeys != null && consumedBlobKeys.size() != blobsLocal.size()) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "a block entity position is not covered by the exported box");
        }
        return new Exported(out.toByteArray(), tileEntities);
    }

    private static BlockPos worldOf(ClipboardStore.Clipboard clip, long blobKey) {
        return new BlockPos(SchematicSupport.unpackX(blobKey) + clip.originX(),
                SchematicSupport.unpackY(blobKey) + clip.originY(),
                SchematicSupport.unpackZ(blobKey) + clip.originZ());
    }
}
