/*
 * Copyright (c) 2026 The delta authors. All rights reserved.
 * SPDX-License-Identifier: MIT
 */
package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import com.aomarai.delta.server.ClipboardStore.Clipboard;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;

/**
 * Structure-file adapter contract (#137, §20.7 :1783-1786): import the
 * native format into the internal record with every hostile limit typed,
 * export a valid file proven by re-import round-trip (the translation the
 * format's template-local coordinates imply is asserted explicitly), and
 * prove the sparse build is O(cells), not O(volume).
 */
class StructureFileAdapterTest {

    private static final long DEFAULT_DECOMPRESSED_CAP = 16L * 1024 * 1024;
    private static final long DEFAULT_BLOB_COUNT = 64L;
    private static final long DEFAULT_BLOB_BYTES = 1024 * 1024;

    private static StructureFileAdapter adapter() {
        return adapter(DEFAULT_DECOMPRESSED_CAP, DEFAULT_BLOB_COUNT, DEFAULT_BLOB_BYTES);
    }

    private static StructureFileAdapter adapter(long decompressedCap, long blobCount,
            long blobBytes) {
        return new StructureFileAdapter(() -> decompressedCap, () -> blobCount,
                () -> blobBytes);
    }

    // --- import / export: the committed-shape happy paths --------------------

    @Test
    void handcraftedFileImportsFieldStable() throws Exception {
        Clipboard clip = adapter().importStructure(SchematicFixtureGenerator.structureFixture(),
                "minecraft:overworld");
        assertEquals(0, clip.originX());
        assertEquals(0, clip.originY());
        assertEquals(0, clip.originZ());
        assertEquals("", clip.author()); // the format stores none; documented
        assertEquals(0L, clip.createdMillis());
        assertEquals("minecraft:overworld", clip.dimension());
        assertEquals(ClipboardStore.DATA_VERSION, clip.dataVersion());
        assertEquals(List.of("delta"), clip.referencedMods());
        assertEquals(List.of(
                BlockDescriptor.of("minecraft:stone"),
                BlockDescriptor.of("minecraft:wheat", "age", "3"),
                BlockDescriptor.of("delta:synthetic_container")),
                List.of(clip.patch().descriptorTable()));
        // Three cells in one section; absent cells stay KEEP.
        assertEquals(1, clip.patch().sections().size());
        CompoundTag blob = clip.blockEntities().get(new BlockPos(2, 2, 2));
        assertNotNull(blob, "blob at the stored position");
        assertEquals(7, blob.getIntOr("charge", -1));
        assertEquals("delta", blob.getStringOr("label", ""));
    }

    @Test
    void exportThenReImportRoundTripsTheRecord() throws Exception {
        StructureFileAdapter adapter = adapter();
        Clipboard original = adapter.importStructure(SchematicFixtureGenerator.structureFixture(),
                "minecraft:the_end");
        byte[] exported = adapter.exportStructure(original,
                SchematicFixtureGenerator.FIXTURE_DATA_VERSION);
        Clipboard reimported = adapter.importStructure(exported, "minecraft:the_end");

        // Fixture cells start at (0,0,0), so export normalization is the
        // identity and the patch round-trips byte-exact.
        assertArrayEquals(original.patch().serialize(), reimported.patch().serialize());
        assertEquals(original.referencedMods(), reimported.referencedMods());
        assertEquals(original.referencedModVersions(), reimported.referencedModVersions());
        assertEquals(original.blockEntities(), reimported.blockEntities());
        assertEquals(original.dimension(), reimported.dimension());
    }

    @Test
    void exportNormalizesOffsetCellsAndRoundTripsTranslated() throws Exception {
        StructureFileAdapter adapter = adapter();
        // Cells at (2,1,3) and (4,3,5): export re-bases to (0,0,0).
        List<CompoundTag> palette = List.of(
                SchematicSupport.blockStateTag(BlockDescriptor.of("minecraft:stone")),
                SchematicSupport.blockStateTag(BlockDescriptor.of("delta:synthetic_container")));
        List<CompoundTag> blocks = List.of(
                SchematicFixtureGenerator.blockEntry(2, 1, 3, 0, null),
                SchematicFixtureGenerator.blockEntry(4, 3, 5, 1,
                        SchematicFixtureGenerator.containerBlob()));
        byte[] file = SchematicFixtureGenerator.structureFile(new int[] {8, 8, 8}, palette,
                blocks, false, false, false);

        Clipboard original = adapter.importStructure(file, "minecraft:overworld");
        byte[] exported = adapter.exportStructure(original, 3465);
        Clipboard reimported = adapter.importStructure(exported, "minecraft:overworld");

        assertArrayEquals(
                original.patch().translated(-2, -1, -3).serialize(),
                reimported.patch().serialize());
        // Blobs shift by the same −origin translation.
        CompoundTag blob = reimported.blockEntities().get(new BlockPos(2, 2, 2));
        assertNotNull(blob, "blob translated into template space");
        assertEquals(7, blob.getIntOr("charge", -1));
    }

    @Test
    void exportIsDeterministicAsTagTree() throws Exception {
        StructureFileAdapter adapter = adapter();
        Clipboard clip = adapter.importStructure(SchematicFixtureGenerator.structureFixture(),
                "minecraft:overworld");
        CompoundTag firstRoot = NbtIo.readCompressed(
                new java.io.ByteArrayInputStream(
                        adapter.exportStructure(clip, 3465)),
                NbtAccounter.create(1024 * 1024));
        CompoundTag secondRoot = NbtIo.readCompressed(
                new java.io.ByteArrayInputStream(
                        adapter.exportStructure(clip, 3465)),
                NbtAccounter.create(1024 * 1024));
        assertEquals(firstRoot, secondRoot);
    }

    // --- import: hostile matrix ----------------------------------------------

    @Test
    void missingSizeRejectsMalformed() throws Exception {
        byte[] file = SchematicFixtureGenerator.structureFile(new int[] {3, 3, 3},
                List.of(SchematicSupport.blockStateTag(BlockDescriptor.of("minecraft:stone"))),
                List.of(), false, false, true);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importStructure(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void garbageRejectsMalformed() {
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importStructure(new byte[] {9, 8, 7, 6}, "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void multiPaletteRejectsTyped() throws Exception {
        byte[] file = SchematicFixtureGenerator.structureFile(new int[] {3, 3, 3},
                List.of(SchematicSupport.blockStateTag(BlockDescriptor.of("minecraft:stone"))),
                List.of(), true, true, false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importStructure(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void entitiesRejectTyped() throws Exception {
        byte[] file = SchematicFixtureGenerator.structureFile(new int[] {3, 3, 3},
                List.of(SchematicSupport.blockStateTag(BlockDescriptor.of("minecraft:stone"))),
                List.of(), true, false, false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importStructure(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void duplicateBlockPosRejectsMalformed() throws Exception {
        List<CompoundTag> palette = List.of(
                SchematicSupport.blockStateTag(BlockDescriptor.of("minecraft:stone")));
        List<CompoundTag> blocks = List.of(
                SchematicFixtureGenerator.blockEntry(1, 1, 1, 0, null),
                SchematicFixtureGenerator.blockEntry(1, 1, 1, 0, null));
        byte[] file = SchematicFixtureGenerator.structureFile(new int[] {3, 3, 3}, palette,
                blocks, false, false, false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importStructure(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void stateOutsidePaletteRejectsMalformed() throws Exception {
        List<CompoundTag> palette = List.of(
                SchematicSupport.blockStateTag(BlockDescriptor.of("minecraft:stone")));
        List<CompoundTag> blocks = List.of(
                SchematicFixtureGenerator.blockEntry(0, 0, 0, 5, null));
        byte[] file = SchematicFixtureGenerator.structureFile(new int[] {3, 3, 3}, palette,
                blocks, false, false, false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importStructure(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void posOutsideSizeRejectsMalformed() throws Exception {
        List<CompoundTag> palette = List.of(
                SchematicSupport.blockStateTag(BlockDescriptor.of("minecraft:stone")));
        List<CompoundTag> blocks = List.of(
                SchematicFixtureGenerator.blockEntry(3, 0, 0, 0, null)); // size is 3³
        byte[] file = SchematicFixtureGenerator.structureFile(new int[] {3, 3, 3}, palette,
                blocks, false, false, false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importStructure(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void oversizedBlobRejectsTooLarge() throws Exception {
        List<CompoundTag> palette = List.of(
                SchematicSupport.blockStateTag(BlockDescriptor.of("delta:synthetic_container")));
        List<CompoundTag> blocks = List.of(
                SchematicFixtureGenerator.blockEntry(0, 0, 0, 0,
                        SchematicFixtureGenerator.containerBlob()));
        byte[] file = SchematicFixtureGenerator.structureFile(new int[] {3, 3, 3}, palette,
                blocks, false, false, false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter(1024 * 1024, 64L, 8L).importStructure(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_TOO_LARGE, codeOf(e));
    }

    @Test
    void tooManyBlobsRejectsTooLarge() throws Exception {
        List<CompoundTag> palette = List.of(
                SchematicSupport.blockStateTag(BlockDescriptor.of("delta:synthetic_container")));
        List<CompoundTag> blocks = List.of(
                SchematicFixtureGenerator.blockEntry(0, 0, 0, 0,
                        SchematicFixtureGenerator.containerBlob()),
                SchematicFixtureGenerator.blockEntry(1, 0, 0, 0,
                        SchematicFixtureGenerator.containerBlob()));
        byte[] file = SchematicFixtureGenerator.structureFile(new int[] {3, 3, 3}, palette,
                blocks, false, false, false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter(1024 * 1024, 1L, DEFAULT_BLOB_BYTES)
                        .importStructure(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_TOO_LARGE, codeOf(e));
    }

    @Test
    void accounterCapRejectsTooLarge() throws Exception {
        byte[] file = SchematicFixtureGenerator.structureFixture();
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter(1L, DEFAULT_BLOB_COUNT, DEFAULT_BLOB_BYTES)
                        .importStructure(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_TOO_LARGE, codeOf(e));
    }

    @Test
    void dimensionOverCeilingRejectsTooLarge() throws Exception {
        byte[] file = SchematicFixtureGenerator.structureFile(new int[] {65536, 1, 1},
                List.of(SchematicSupport.blockStateTag(BlockDescriptor.of("minecraft:stone"))),
                List.of(), false, false, false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importStructure(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_TOO_LARGE, codeOf(e));
    }

    @Test
    void sparseScatteredFileCostsCellsNotVolume() throws Exception {
        // A 60001³ declared box with two scattered cells: the sparse TreeMap
        // build must complete instantly (§20.7 hostile limits; L74).
        List<CompoundTag> palette = List.of(
                SchematicSupport.blockStateTag(BlockDescriptor.of("minecraft:stone")));
        List<CompoundTag> blocks = List.of(
                SchematicFixtureGenerator.blockEntry(0, 0, 0, 0, null),
                SchematicFixtureGenerator.blockEntry(60000, 60000, 60000, 0, null));
        byte[] file = SchematicFixtureGenerator.structureFile(new int[] {60001, 60001, 60001},
                palette, blocks, false, false, false);
        Clipboard clip = adapter().importStructure(file, "minecraft:overworld");
        // The assertion that matters is that we got here at all: two cells in
        // two far-apart sections, no O(volume) walk (§20.7 hostile limits).
        assertEquals(2, clip.patch().sections().size());
        assertEquals(1, clip.patch().descriptorTable().length); // stone only
    }

    // --- export: hostile clips ------------------------------------------------

    @Test
    void emptyPatchExportRejectsMalformed() {
        Clipboard empty = new Clipboard(Patch.empty(), 0, 0, 0, "minecraft:overworld", 0L, "",
                ClipboardStore.DATA_VERSION, List.of(), List.of(), Map.of());
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().exportStructure(empty, 3465));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void spanOverCeilingExportRejectsTooLarge() {
        // Sections 65536 cells apart → span 65537 > the ceiling.
        BlockDescriptor stone = BlockDescriptor.of("minecraft:stone");
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(refs, -1);
        refs[0] = 0;
        List<SectionDelta> sections = List.of(
                SectionDelta.fromDescriptorRefs(0, 0, 0, refs),
                SectionDelta.fromDescriptorRefs(0, 4096, 0, refs));
        Patch patch = Patch.of(new BlockDescriptor[] {stone}, sections);
        Clipboard clip = new Clipboard(patch, 0, 0, 0, "minecraft:overworld", 0L, "",
                ClipboardStore.DATA_VERSION, List.of(), List.of(), Map.of());
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().exportStructure(clip, 3465));
        assertEquals(ErrorCode.E_TOO_LARGE, codeOf(e));
    }

    private static ErrorCode codeOf(DeltaException e) {
        return e.code();
    }
}
