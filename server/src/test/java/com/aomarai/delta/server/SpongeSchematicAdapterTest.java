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
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;

/**
 * Sponge schematic adapter contract (#137, §20.7 :1783-1786): import the
 * community format into the internal record with every hostile limit typed,
 * and export a valid community format proven by re-import round-trip. The
 * handcraft helpers are {@link SchematicFixtureGenerator}'s builders; caps
 * are the seam constructor (§21.9), and no server bootstrap is involved.
 */
class SpongeSchematicAdapterTest {

    private static final long DEFAULT_DECOMPRESSED_CAP = 16L * 1024 * 1024;
    private static final long DEFAULT_BLOB_COUNT = 64L;
    private static final long DEFAULT_BLOB_BYTES = 1024 * 1024;

    private static SpongeSchematicAdapter adapter() {
        return adapter(DEFAULT_DECOMPRESSED_CAP, DEFAULT_BLOB_COUNT, DEFAULT_BLOB_BYTES);
    }

    private static SpongeSchematicAdapter adapter(long decompressedCap, long blobCount,
            long blobBytes) {
        return new SpongeSchematicAdapter(() -> decompressedCap, () -> blobCount,
                () -> blobBytes);
    }

    private static ErrorCode codeOf(DeltaException e) {
        return e.code();
    }

    // --- import: the committed-shape happy path ----------------------------

    @Test
    void handcraftedFileImportsFieldStable() throws Exception {
        byte[] file = SchematicFixtureGenerator.spongeFixture();
        Clipboard clip = adapter().importSchematic(file, "minecraft:overworld");
        assertEquals(100, clip.originX());
        assertEquals(-60, clip.originY());
        assertEquals(200, clip.originZ());
        assertEquals(SchematicFixtureGenerator.FIXTURE_AUTHOR, clip.author());
        assertEquals(SchematicFixtureGenerator.FIXTURE_DATE, clip.createdMillis());
        assertEquals("minecraft:overworld", clip.dimension());
        assertEquals(ClipboardStore.DATA_VERSION, clip.dataVersion());
        assertEquals(List.of("delta"), clip.referencedMods());
        assertEquals(ClipboardMetadata.resolveVersions(List.of("delta")),
                clip.referencedModVersions());
        // 24 cells across one section; three distinct blocks + air explicit.
        assertEquals(1, clip.patch().sections().size());
        assertEquals(4, clip.patch().descriptorTable().length);
        // The BE blob lands on its world cell: offset (100,-60,200) + local (2,1,1).
        CompoundTag blob = clip.blockEntities().get(new BlockPos(102, -59, 201));
        assertNotNull(blob, "blob at the world cell");
        assertEquals(7, blob.getIntOr("charge", -1));
        assertEquals("delta", blob.getStringOr("label", ""));
    }

    @Test
    void exportThenReImportRoundTripsTheRecord() throws Exception {
        SpongeSchematicAdapter adapter = adapter();
        Clipboard original = adapter.importSchematic(SchematicFixtureGenerator.spongeFixture(),
                "minecraft:the_nether");
        byte[] exported = adapter.exportSchematic(original, "bp-roundtrip",
                SchematicFixtureGenerator.FIXTURE_DATA_VERSION);
        Clipboard reimported = adapter.importSchematic(exported, "minecraft:the_nether");

        assertArrayEquals(original.patch().serialize(), reimported.patch().serialize());
        assertEquals(original.originX(), reimported.originX());
        assertEquals(original.originY(), reimported.originY());
        assertEquals(original.originZ(), reimported.originZ());
        assertEquals(original.author(), reimported.author());
        assertEquals(original.createdMillis(), reimported.createdMillis());
        assertEquals(original.dimension(), reimported.dimension());
        assertEquals(original.referencedMods(), reimported.referencedMods());
        assertEquals(original.referencedModVersions(), reimported.referencedModVersions());
        assertEquals(original.blockEntities(), reimported.blockEntities());
    }

    @Test
    void exportIsDeterministicAsTagTree() throws Exception {
        SpongeSchematicAdapter adapter = adapter();
        Clipboard clip = adapter.importSchematic(SchematicFixtureGenerator.spongeFixture(),
                "minecraft:overworld");
        byte[] first = adapter.exportSchematic(clip, "bp-a", 3465);
        byte[] second = adapter.exportSchematic(clip, "bp-a", 3465);
        CompoundTag firstRoot = NbtIo.readCompressed(
                new java.io.ByteArrayInputStream(first),
                net.minecraft.nbt.NbtAccounter.create(1024 * 1024));
        CompoundTag secondRoot = NbtIo.readCompressed(
                new java.io.ByteArrayInputStream(second),
                net.minecraft.nbt.NbtAccounter.create(1024 * 1024));
        // gzip framing can differ; the content contract is the tag tree (§21.12).
        assertEquals(firstRoot, secondRoot);
    }

    // --- import: hostile matrix --------------------------------------------

    @Test
    void wrongFormatVersionRejectsTyped() throws Exception {
        byte[] file = rewriteVersion(SchematicFixtureGenerator.spongeFixture(), 2);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importSchematic(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_VERSION, codeOf(e));
    }

    @Test
    void garbageRejectsMalformed() {
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importSchematic(new byte[] {1, 2, 3, 4, 5},
                        "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void zeroDimensionRejectsMalformed() throws Exception {
        byte[] file = SchematicFixtureGenerator.spongeFile(3, 0, 4, 2, null,
                Map.of("minecraft:stone", 0), new byte[0], List.of(), "", 0L, List.of(), false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importSchematic(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void volumeOverCapRejectsTooLarge() throws Exception {
        // 3000^3 = 2.7e10 cells > the 16 MiB cap (≥1 byte per cell), with no
        // payload behind it: the volume gate must fire before any decode.
        byte[] file = SchematicFixtureGenerator.spongeFile(3, 3000, 3000, 3000, null,
                Map.of(), new byte[0], List.of(), "", 0L, List.of(), false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importSchematic(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_TOO_LARGE, codeOf(e));
    }

    @Test
    void coordinateSpaceOverflowRejectsTooLarge() throws Exception {
        byte[] file = SchematicFixtureGenerator.spongeFile(3, 16, 1, 1,
                new int[] {Integer.MAX_VALUE - 1, 0, 0},
                Map.of("minecraft:stone", 0), new byte[16], List.of(), "", 0L, List.of(),
                false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importSchematic(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_TOO_LARGE, codeOf(e));
    }

    @Test
    void paletteIndexOutsidePaletteRejectsMalformed() throws Exception {
        // One cell references index 9, palette has 3 entries.
        byte[] data = SchematicFixtureGenerator.varints(0, 1, 9);
        byte[] file = SchematicFixtureGenerator.spongeFile(3, 3, 1, 1, null,
                Map.of("minecraft:stone", 0, "minecraft:air", 1, "minecraft:dirt", 2), data,
                List.of(), "", 0L, List.of(), false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importSchematic(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void duplicatePaletteIndexRejectsMalformed() throws Exception {
        CompoundTag root = decode(SchematicFixtureGenerator.spongeFixture());
        root.getCompoundOrEmpty("Blocks").getCompoundOrEmpty("Palette")
                .putInt("minecraft:air", 0); // stone already owns index 0
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importSchematic(compress(root), "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void trailingDataBytesRejectMalformed() throws Exception {
        CompoundTag root = decode(SchematicFixtureGenerator.spongeFixture());
        byte[] data = root.getCompoundOrEmpty("Blocks").getByteArray("Data")
                .orElseThrow(AssertionError::new);
        byte[] padded = Arrays.copyOf(data, data.length + 1);
        padded[data.length] = 2; // one extra varint byte past the volume
        root.getCompoundOrEmpty("Blocks").putByteArray("Data", padded);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importSchematic(compress(root), "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void truncatedDataRejectsMalformed() throws Exception {
        CompoundTag root = decode(SchematicFixtureGenerator.spongeFixture());
        byte[] data = root.getCompoundOrEmpty("Blocks").getByteArray("Data")
                .orElseThrow(AssertionError::new);
        root.getCompoundOrEmpty("Blocks").putByteArray("Data",
                Arrays.copyOf(data, data.length - 1));
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importSchematic(compress(root), "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void entitiesRejectTyped() throws Exception {
        byte[] file = SchematicFixtureGenerator.spongeFile(3, 4, 3, 2,
                new int[] {100, -60, 200},
                Map.of("minecraft:stone", 0), SchematicFixtureGenerator.varints(
                        0, 0, 0, 0,
                        0, 0, 0, 0,
                        0, 0, 0, 0,
                        0, 0, 0, 0,
                        0, 0, 0, 0,
                        0, 0, 0, 0),
                List.of(), "", 0L, List.of(), true);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importSchematic(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void blobIdMismatchRejectsMalformed() throws Exception {
        // Cell (0,0,0) is stone; the blob's Id claims a different block, so
        // the single decode pass must reject the TileEntity.
        byte[] data = SchematicFixtureGenerator.varints(0, 0, 0);
        CompoundTag wrongId = SchematicFixtureGenerator.tileEntity(0, 0, 0,
                "minecraft:dirt", SchematicFixtureGenerator.containerBlob());
        byte[] file = SchematicFixtureGenerator.spongeFile(3, 3, 1, 1, null,
                Map.of("minecraft:stone", 0), data, List.of(wrongId), "", 0L, List.of(), false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importSchematic(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void blobPosOutsideVolumeRejectsMalformed() throws Exception {
        byte[] data = SchematicFixtureGenerator.varints(0, 0, 0);
        CompoundTag far = SchematicFixtureGenerator.tileEntity(7, 0, 0,
                "minecraft:stone", SchematicFixtureGenerator.containerBlob());
        byte[] file = SchematicFixtureGenerator.spongeFile(3, 3, 1, 1, null,
                Map.of("minecraft:stone", 0), data, List.of(far), "", 0L, List.of(), false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importSchematic(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void duplicateBlobPosRejectsMalformed() throws Exception {
        byte[] data = SchematicFixtureGenerator.varints(0, 0, 0);
        CompoundTag first = SchematicFixtureGenerator.tileEntity(0, 0, 0,
                "minecraft:stone", SchematicFixtureGenerator.containerBlob());
        byte[] file = SchematicFixtureGenerator.spongeFile(3, 3, 1, 1, null,
                Map.of("minecraft:stone", 0), data, List.of(first, first), "", 0L, List.of(),
                false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importSchematic(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void oversizedBlobRejectsTooLarge() throws Exception {
        // Seam cap 8 bytes; the fixture blob is larger.
        byte[] data = SchematicFixtureGenerator.varints(0, 0, 0, 0);
        byte[] file = SchematicFixtureGenerator.spongeFile(3, 4, 1, 1, null,
                Map.of("delta:synthetic_container", 0), data,
                List.of(SchematicFixtureGenerator.tileEntity(0, 0, 0,
                        "delta:synthetic_container", SchematicFixtureGenerator.containerBlob())),
                "", 0L, List.of(), false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter(1024 * 1024, 64L, 8L).importSchematic(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_TOO_LARGE, codeOf(e));
    }

    @Test
    void tooManyBlobsRejectsTooLarge() throws Exception {
        // 2x1x1 volume, both cells are containers, seam cap 1.
        byte[] data = SchematicFixtureGenerator.varints(0, 0);
        List<CompoundTag> blobs = List.of(
                SchematicFixtureGenerator.tileEntity(0, 0, 0, "delta:synthetic_container",
                        SchematicFixtureGenerator.containerBlob()),
                SchematicFixtureGenerator.tileEntity(1, 0, 0, "delta:synthetic_container",
                        SchematicFixtureGenerator.containerBlob()));
        byte[] file = SchematicFixtureGenerator.spongeFile(3, 2, 1, 1, null,
                Map.of("delta:synthetic_container", 0), data, blobs, "", 0L, List.of(), false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter(1024 * 1024, 1L, DEFAULT_BLOB_BYTES)
                        .importSchematic(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_TOO_LARGE, codeOf(e));
    }

    @Test
    void wildcardPaletteEntryRejectsMalformed() throws Exception {
        byte[] file = SchematicFixtureGenerator.spongeFile(3, 1, 1, 1, null,
                Map.of("minecraft:*", 0), new byte[1], List.of(), "", 0L, List.of(), false);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().importSchematic(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void accounterCapRejectsTooLarge() throws Exception {
        // A 1-byte cap on the NbtAccounter: any real payload trips it first.
        byte[] file = SchematicFixtureGenerator.spongeFixture();
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter(1L, DEFAULT_BLOB_COUNT, DEFAULT_BLOB_BYTES)
                        .importSchematic(file, "minecraft:overworld"));
        assertEquals(ErrorCode.E_TOO_LARGE, codeOf(e));
    }

    // --- export: hostile clips ----------------------------------------------

    @Test
    void emptyPatchExportRejectsMalformed() {
        Clipboard empty = new Clipboard(Patch.empty(), 0, 0, 0, "minecraft:overworld", 0L, "",
                ClipboardStore.DATA_VERSION, List.of(), List.of(), Map.of());
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().exportSchematic(empty, "bp-empty", 3465));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void blobOnAirCellExportRejectsMalformed() {
        // A KEEP cell with a blob: the export box cannot represent it.
        BlockDescriptor stone = BlockDescriptor.of("minecraft:stone");
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(refs, -1);
        refs[0] = 0; // (0,0,0) stone; (1,0,0) stays KEEP
        Patch patch = Patch.of(new BlockDescriptor[] {stone},
                List.of(SectionDelta.fromDescriptorRefs(0, 0, 0, refs)));
        Map<BlockPos, CompoundTag> blobs = Map.of(new BlockPos(1, 0, 0),
                SchematicFixtureGenerator.containerBlob());
        Clipboard clip = new Clipboard(patch, 0, 0, 0, "minecraft:overworld", 0L, "",
                ClipboardStore.DATA_VERSION, List.of(), List.of(), blobs);
        DeltaException e = assertThrows(DeltaException.class,
                () -> adapter().exportSchematic(clip, "bp-keep", 3465));
        assertEquals(ErrorCode.E_MALFORMED, codeOf(e));
    }

    @Test
    void spanOverCeilingExportRejectsTooLarge() {
        // Two sections 65536 cells apart → span 65537 > the 65535 ceiling.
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
                () -> adapter().exportSchematic(clip, "bp-span", 3465));
        assertEquals(ErrorCode.E_TOO_LARGE, codeOf(e));
    }

    // --- NBT helpers --------------------------------------------------------

    private static CompoundTag decode(byte[] gzipped) throws IOException {
        return NbtIo.readCompressed(new java.io.ByteArrayInputStream(gzipped),
                net.minecraft.nbt.NbtAccounter.create(1024 * 1024));
    }

    private static byte[] compress(CompoundTag root) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(root, out);
        return out.toByteArray();
    }

    private static byte[] rewriteVersion(byte[] gzipped, int version) throws IOException {
        CompoundTag root = decode(gzipped);
        root.putInt("Version", version);
        return compress(root);
    }
}
