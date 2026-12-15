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
import java.util.TreeMap;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;

/**
 * Import/export adapter for the game's native structure files (§20.7
 * :1783-1786, the second community format named there).
 *
 * <p>File shape (verified against {@code StructureTemplate.save}/{@code
 * load} bytecode, 1.21.11): gzip-compressed NBT whose root compound
 * carries {@code DataVersion:int}, {@code size:int[3]} (ListTag of ints),
 * {@code palette:ListTag} of {@code NbtUtils.writeBlockState} shapes
 * ({@code {Name, Properties}}) — or the multi-region {@code palettes}
 * shape, which this adapter rejects with a typed error (jigsaw-only; the
 * single palette is what structure blocks and community tools write) —
 * {@code blocks:ListTag} of {@code {pos:int[3], state:int, nbt:CompoundTag}}
 * with template-local positions, and {@code entities:ListTag}. Block-entity
 * data rides on the {@code nbt} field of the block entry, keyed by its
 * position, exactly like the capture pipeline (§4.5 order, #124); a
 * non-empty {@code entities} list is a typed rejection because entity
 * editing is out of scope (#137, design :377-378).
 *
 * <p>Semantics: the file stores template-local coordinates (0-based) and
 * omits air — absent cells are untouched on placement, so import maps them
 * to KEEP and the record origin is (0, 0, 0). Export normalizes cells to
 * the template origin (structure files carry no offset), so a re-import
 * records origin (0, 0, 0) and the patch translated by −origin; patch
 * shape, blob placement, and block states round-trip, author/mods/date do
 * not (the format stores none of them — {@code StructureTemplate.save}
 * does not serialize the author either; verified in bytecode). {@code
 * DataVersion} is a caller-supplied export parameter: {@code SharedConstants}
 * bootstraps the mod loader and fails on a bare JVM (observed), so the
 * adapter never touches it.
 *
 * <p>Limits mirror the sponge adapter and the upload path (§20.7 same
 * bounds): decompressed cap as the NbtAccounter quota, palette bound core
 * {@link Patch#MAX_DESCRIPTORS}, entity/blob bounds from the
 * {@code schematic_max_*} config keys, per-axis dimension ceiling
 * {@link SchematicSupport#MAX_FILE_DIMENSION}, string lengths per §20.7.
 * No registry access anywhere — blockstate tags are built and read as
 * {@code {Name, Properties}} compounds directly.
 */
final class StructureFileAdapter {

    static final StructureFileAdapter INSTANCE = new StructureFileAdapter(
            DeltaConfig.UPLOAD_DECOMPRESSED_BYTES::get,
            DeltaConfig.SCHEMATIC_MAX_BLOCK_ENTITIES::get,
            DeltaConfig.SCHEMATIC_MAX_BLOB_BYTES::get);

    private final LongSupplier decompressedCapBytes;
    private final LongSupplier blockEntitiesCap;
    private final LongSupplier blobBytesCap;

    StructureFileAdapter(LongSupplier decompressedCapBytes, LongSupplier blockEntitiesCap,
            LongSupplier blobBytesCap) {
        this.decompressedCapBytes = decompressedCapBytes;
        this.blockEntitiesCap = blockEntitiesCap;
        this.blobBytesCap = blobBytesCap;
    }

    /**
     * Parses a structure file into the §20.7 internal record. The dimension
     * is the caller's (structure files carry none); referenced mods derive
     * from the descriptor table like every other import path; author is
     * empty and the creation date zero because the format stores neither.
     */
    ClipboardStore.Clipboard importStructure(byte[] gzipped, String dimension)
            throws DeltaException {
        CompoundTag root = SchematicSupport.readRoot(gzipped, decompressedCapBytes.getAsLong());
        if (!root.contains("size")) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "structure file has no size tag");
        }
        int[] size = SchematicSupport.readPosTriple(root, "size");
        if (size[0] <= 0 || size[1] <= 0 || size[2] <= 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "structure size has a non-positive axis");
        }
        checkDimensionCap(size[0], size[1], size[2]);

        if (root.contains("palettes")) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "multi-palette structure files (the jigsaw-only shape) are not supported"
                            + " by this adapter; re-save with a single palette");
        }
        ListTag palette = root.getListOrEmpty("palette");
        if (palette.size() > Patch.MAX_DESCRIPTORS) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "structure palette of " + palette.size() + " exceeds the descriptor cap "
                            + Patch.MAX_DESCRIPTORS + " (§20.7)");
        }
        BlockDescriptor[] paletteEntries = new BlockDescriptor[palette.size()];
        for (int i = 0; i < palette.size(); i++) {
            paletteEntries[i] = SchematicSupport.descriptorOfTag(palette.getCompoundOrEmpty(i));
        }

        if (!root.getListOrEmpty("entities").isEmpty()) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "structure file carries " + root.getListOrEmpty("entities").size()
                            + " entity entries; entity content is out of scope for blueprints"
                            + " (#137, design :377-378)");
        }

        // Cells: template-local packed key → palette index; blobs: same key
        // → tag. Duplicate positions are rejected (dedup discipline, §21.12).
        // TreeMap so the descriptor table builds in (y, z, x) cell order —
        // the packed key's natural long order — deterministically (§21.12).
        Map<Long, Integer> cells = new TreeMap<>();
        Map<Long, CompoundTag> blobs = new LinkedHashMap<>();
        long countCap = blockEntitiesCap.getAsLong();
        long sizeCap = blobBytesCap.getAsLong();
        ListTag blocks = root.getListOrEmpty("blocks");
        for (int i = 0; i < blocks.size(); i++) {
            CompoundTag block = blocks.getCompoundOrEmpty(i);
            int[] pos = SchematicSupport.readPosTriple(block, "pos");
            int lx = pos[0];
            int ly = pos[1];
            int lz = pos[2];
            if (lx < 0 || lx >= size[0] || ly < 0 || ly >= size[1] || lz < 0 || lz >= size[2]) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "block at (" + lx + ", " + ly + ", " + lz + ") is outside the declared"
                                + " size " + size[0] + "x" + size[1] + "x" + size[2]);
            }
            int state = block.getIntOr("state", -1);
            if (state < 0 || state >= paletteEntries.length) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "block at (" + lx + ", " + ly + ", " + lz + ") references state " + state
                                + " outside the palette of " + paletteEntries.length);
            }
            long key = SchematicSupport.packLocal(lx, ly, lz);
            if (cells.putIfAbsent(key, state) != null) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "duplicate block position (" + lx + ", " + ly + ", " + lz + ")");
            }
            CompoundTag nbt = block.getCompound("nbt").orElse(null);
            if (nbt != null) {
                if (blobs.size() >= countCap) {
                    throw new DeltaException(ErrorCode.E_TOO_LARGE,
                            "structure file carries more than " + countCap + " block entities"
                                    + " (§20.7)");
                }
                if (nbt.sizeInBytes() > sizeCap) {
                    throw new DeltaException(ErrorCode.E_TOO_LARGE,
                            "block entity at (" + lx + ", " + ly + ", " + lz + ") is "
                                    + nbt.sizeInBytes() + " bytes, cap is " + sizeCap
                                    + " (§20.7)");
                }
                blobs.put(key, nbt);
            }
        }

        Patch patch = decodePatch(cells, paletteEntries);
        List<String> mods = ClipboardArtifact.referencedModsOf(patch.descriptorTable());
        Map<BlockPos, CompoundTag> worldBlobs = new LinkedHashMap<>();
        for (Map.Entry<Long, CompoundTag> blob : blobs.entrySet()) {
            long key = blob.getKey();
            worldBlobs.put(new BlockPos(SchematicSupport.unpackX(key),
                    SchematicSupport.unpackY(key), SchematicSupport.unpackZ(key)),
                    blob.getValue());
        }
        return new ClipboardStore.Clipboard(patch, 0, 0, 0, dimension, 0L, "",
                ClipboardStore.DATA_VERSION, mods, ClipboardMetadata.resolveVersions(mods),
                worldBlobs);
    }

    /**
     * Serializes the internal record as a structure file. Cells are
     * normalized to the template origin (structure files carry no offset);
     * {@code dataVersion} is the game data version, caller-supplied (class
     * javadoc). Author, mods, and creation date are not representable and
     * are dropped — documented, not lost silently.
     */
    byte[] exportStructure(ClipboardStore.Clipboard clip, int dataVersion) throws DeltaException {
        ClipboardTransforms.Bounds bounds = ClipboardTransforms.scan(clip.patch())
                .orElseThrow(() -> new DeltaException(ErrorCode.E_MALFORMED,
                        "an empty patch has nothing to export as a structure file"));
        long spanX = bounds.maxX() - bounds.minX() + 1;
        long spanY = bounds.maxY() - bounds.minY() + 1;
        long spanZ = bounds.maxZ() - bounds.minZ() + 1;
        checkDimensionCap(spanX, spanY, spanZ);
        int tx = (int) bounds.minX();
        int ty = (int) bounds.minY();
        int tz = (int) bounds.minZ();

        // Palette: every descriptor in the table, canonical text, sorted for
        // byte-stable fixtures (§21.12 determinism). Air needs no entry —
        // structure files omit absent cells by design.
        List<String> paletteTexts = new ArrayList<>(clip.patch().descriptorTable().length);
        for (BlockDescriptor descriptor : clip.patch().descriptorTable()) {
            paletteTexts.add(new BlockReference.Exact(descriptor).serialize());
        }
        Collections.sort(paletteTexts);
        Map<String, Integer> paletteIndex = new HashMap<>();
        for (int i = 0; i < paletteTexts.size(); i++) {
            paletteIndex.put(paletteTexts.get(i), i);
        }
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

        Map<Long, CompoundTag> blobsLocal = localizeBlobs(clip, bounds, spanX, spanY, spanZ);
        long countCap = blockEntitiesCap.getAsLong();
        if (blobsLocal.size() > countCap) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "structure file carries " + blobsLocal.size() + " block entities, cap is "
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

        ListTag palette = new ListTag();
        for (String text : paletteTexts) {
            palette.add(SchematicSupport.blockStateTag(
                    SchematicSupport.descriptorOfText(text)));
        }
        ListTag blocks = new ListTag();
        Set<Long> consumedBlobKeys = blobsLocal.isEmpty() ? null : new HashSet<>();
        // Deterministic order: patch sections (sorted y, z, x), cells in
        // local-index order within each section — the §21.1 local layout.
        List<SectionDelta> sections = clip.patch().sections();
        for (SectionDelta section : sections) {
            int[] states = section.states();
            int[] localToDescriptor = section.localToDescriptor();
            long baseX = (long) section.sectionX() << 4;
            long baseY = (long) section.sectionY() << 4;
            long baseZ = (long) section.sectionZ() << 4;
            for (int i = 0; i < states.length; i++) {
                if (states[i] == SectionDelta.KEEP) {
                    continue;
                }
                long wx = baseX + (i & 15);
                long wy = baseY + (i >> 8);
                long wz = baseZ + ((i >> 4) & 15);
                int lx = (int) (wx - tx);
                int ly = (int) (wy - ty);
                int lz = (int) (wz - tz);
                CompoundTag block = new CompoundTag();
                ListTag posTag = new ListTag();
                posTag.add(IntTag.valueOf(lx));
                posTag.add(IntTag.valueOf(ly));
                posTag.add(IntTag.valueOf(lz));
                block.put("pos", posTag);
                block.putInt("state", refToPaletteIndex[localToDescriptor[states[i]]]);
                if (consumedBlobKeys != null) {
                    long blobKey = SchematicSupport.packLocal(lx, ly, lz);
                    CompoundTag blob = blobsLocal.get(blobKey);
                    if (blob != null) {
                        if (!consumedBlobKeys.add(blobKey)) {
                            throw new DeltaException(ErrorCode.E_MALFORMED,
                                    "duplicate block entity at local (" + lx + ", " + ly + ", "
                                            + lz + ")");
                        }
                        block.put("nbt", blob);
                    }
                }
                blocks.add(block);
            }
        }
        if (consumedBlobKeys != null && consumedBlobKeys.size() != blobsLocal.size()) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "a block entity position is not covered by an exported cell");
        }

        CompoundTag root = new CompoundTag();
        root.putInt("DataVersion", dataVersion);
        ListTag sizeTag = new ListTag();
        sizeTag.add(IntTag.valueOf((int) spanX));
        sizeTag.add(IntTag.valueOf((int) spanY));
        sizeTag.add(IntTag.valueOf((int) spanZ));
        root.put("size", sizeTag);
        root.put("palette", palette);
        root.put("blocks", blocks);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            NbtIo.writeCompressed(root, out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new DeltaException(ErrorCode.E_INTERNAL,
                    "structure file serialization failed: " + e);
        }
    }

    // --- internals ---------------------------------------------------------

    private static void checkDimensionCap(long width, long height, long length)
            throws DeltaException {
        if (width > SchematicSupport.MAX_FILE_DIMENSION
                || height > SchematicSupport.MAX_FILE_DIMENSION
                || length > SchematicSupport.MAX_FILE_DIMENSION) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "structure dimension exceeds the ceiling " + SchematicSupport.MAX_FILE_DIMENSION
                            + " (§20.7)");
        }
    }

    /**
     * Sparse section build: cells grouped by section into a TreeMap keyed
     * (sy, sz, sx) — the order Patch requires — so a scattered file with a
     * huge declared size costs O(cells), never O(volume) (§20.7 hostile
     * limits; L74 allocation discipline). All-KEEP sections cannot arise:
     * every emitted section holds at least one cell.
     */
    private Patch decodePatch(Map<Long, Integer> cells, BlockDescriptor[] paletteEntries)
            throws DeltaException {
        List<BlockDescriptor> descriptors = new ArrayList<>();
        Map<BlockDescriptor, Integer> table = new HashMap<>();
        TreeMap<Long, int[]> sectionRefs = new TreeMap<>();
        for (Map.Entry<Long, Integer> cell : cells.entrySet()) {
            long key = cell.getKey();
            int lx = SchematicSupport.unpackX(key);
            int ly = SchematicSupport.unpackY(key);
            int lz = SchematicSupport.unpackZ(key);
            // Local coordinates are 0-based and bounded by MAX_FILE_DIMENSION,
            // so section coordinates fit 12 bits each and the packed key
            // orders exactly like (y, z, x).
            long sectionKey = ((long) (ly >> 4) << 24) | ((long) (lz >> 4) << 12) | (lx >> 4);
            int[] refs = sectionRefs.get(sectionKey);
            if (refs == null) {
                refs = new int[SectionDelta.SECTION_VOLUME];
                Arrays.fill(refs, -1);
                sectionRefs.put(sectionKey, refs);
            }
            BlockDescriptor descriptor = paletteEntries[cell.getValue()];
            Integer ref = table.get(descriptor);
            if (ref == null) {
                ref = descriptors.size();
                table.put(descriptor, ref);
                descriptors.add(descriptor);
            }
            refs[((ly & 15) << 8) | ((lz & 15) << 4) | (lx & 15)] = ref;
        }
        List<SectionDelta> sections = new ArrayList<>(sectionRefs.size());
        for (Map.Entry<Long, int[]> entry : sectionRefs.entrySet()) {
            long sectionKey = entry.getKey();
            sections.add(SectionDelta.fromDescriptorRefs((int) (sectionKey & 0xFFFL),
                    (int) (sectionKey >> 24), (int) (sectionKey >> 12 & 0xFFFL), entry.getValue()));
        }
        return Patch.of(descriptors.toArray(new BlockDescriptor[0]), sections);
    }

    /** World-keyed blobs → template-local keyed, covered-cell-bounded. */
    private static Map<Long, CompoundTag> localizeBlobs(ClipboardStore.Clipboard clip,
            ClipboardTransforms.Bounds bounds, long spanX, long spanY, long spanZ)
            throws DeltaException {
        if (clip.blockEntities().isEmpty()) {
            return Map.of();
        }
        Map<Long, CompoundTag> local = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, CompoundTag> blob : clip.blockEntities().entrySet()) {
            BlockPos pos = blob.getKey();
            long lx = (long) pos.getX() - bounds.minX();
            long ly = (long) pos.getY() - bounds.minY();
            long lz = (long) pos.getZ() - bounds.minZ();
            if (lx < 0 || lx >= spanX || ly < 0 || ly >= spanY || lz < 0 || lz >= spanZ) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "block entity at " + pos.toShortString()
                                + " sits outside the exported structure volume");
            }
            local.put(SchematicSupport.packLocal((int) lx, (int) ly, (int) lz), blob.getValue());
        }
        return local;
    }
}
