/*
 * Copyright (c) 2026 The delta authors. All rights reserved.
 * SPDX-License-Identifier: MIT
 */
package com.aomarai.delta.server;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.BlockReference;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.Patch;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtAccounterException;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;

/**
 * Shared mechanics for the community-format adapters (§20.7 :1783-1786):
 * gzip-NBT reading under the same decompressed cap as the upload path
 * (§20.6, #136), the canonical block-reference text grammar (core
 * {@link BlockReference}), the structure-file blockstate tag shape
 * ({@code NbtUtils.writeBlockState} output, mirrored without the registry),
 * and the unsigned varint codec used by the sponge v3 palette data.
 *
 * <p>Package-private like every other collaborator in this package: the two
 * adapters are the surface (§20.7 "adapters are separate classes"); this
 * class holds no policy of its own.
 */
final class SchematicSupport {

    /**
     * Per-axis dimension ceiling for community schematic files: the sponge
     * format stores Width/Height/Length as unsigned shorts, and a structure
     * file larger than this is far beyond anything a structure block can
     * hold. §20.7 hostile limits; the same-bounds-as-M7-C discipline from
     * the #137 acceptance list.
     */
    static final int MAX_FILE_DIMENSION = 65_535;

    /**
     * Per-string ceiling for free-form file strings (metadata names,
     * authors, required-mod entries): the internal format's dimension-string
     * bound (§20.7 / {@code ClipboardArtifact.MAX_DIMENSION_BYTES}).
     */
    static final int MAX_FILE_STRING_BYTES = 256;

    /** Cap on free-form list lengths parsed out of a file (mods): mirrors the palette cap. */
    static final int MAX_FILE_LIST_LENGTH = Patch.MAX_DESCRIPTORS;

    private SchematicSupport() {
    }

    /**
     * Reads a gzip-compressed NBT file under the upload path's decompressed
     * cap. Quota exhaustion is E_TOO_LARGE (a size violation, matching the
     * upload path's decomposition of the same failure); unreadable or
     * malformed content is E_MALFORMED. The Error arm is the hostile-input
     * contract (§20.7): vanilla's own diagnostics path (readTagSafe →
     * CrashReport → SharedConstants) needs the mod loader and fails as an
     * ExceptionInInitializerError outside one — the same bytes are a typed
     * rejection in production and must never crash the parse here.
     */
    static CompoundTag readRoot(byte[] gzipped, long decompressedCapBytes) throws DeltaException {
        try {
            return NbtIo.readCompressed(new ByteArrayInputStream(gzipped),
                    NbtAccounter.create(decompressedCapBytes));
        } catch (NbtAccounterException e) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "schematic decompresses past the " + decompressedCapBytes
                            + "-byte cap (§20.6): " + e);
        } catch (IOException | RuntimeException | Error e) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "schematic is not readable gzip NBT: " + e);
        }
    }

    /**
     * Canonical blockstate text ("minecraft:wheat[age=3]") → descriptor, via
     * the core grammar so every upload-path bound (id shape, name bytes,
     * property caps, MAX_TEXT_LENGTH) is enforced identically (§20.7).
     * Wildcards and tag references are rejected: a schematic cell is one
     * block, not a pattern (#137 scope).
     */
    static BlockDescriptor descriptorOfText(String text) throws DeltaException {
        BlockReference ref = BlockReference.parse(text); // typed: E_MALFORMED / E_TOO_LARGE
        if (!(ref instanceof BlockReference.Exact exact)) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "schematic entries must be exact blocks, got: " + text);
        }
        return exact.descriptor();
    }

    /**
     * The structure-file blockstate shape ({@code NbtUtils.writeBlockState}
     * output): {@code {Name, Properties{key: value}}} — built without the
     * registry so a bare JVM can export (hard rule: MC ground truth only
     * through verified accessors).
     */
    static CompoundTag blockStateTag(BlockDescriptor descriptor) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Name", descriptor.name());
        int count = descriptor.propertyCount();
        if (count > 0) {
            CompoundTag properties = new CompoundTag();
            String[] keys = descriptor.propertyKeys();
            String[] values = descriptor.propertyValues();
            for (int i = 0; i < count; i++) {
                properties.putString(keys[i], values[i]);
            }
            tag.put("Properties", properties);
        }
        return tag;
    }

    /** Inverse of {@link #blockStateTag}: typed on every step. */
    static BlockDescriptor descriptorOfTag(CompoundTag tag) throws DeltaException {
        String name = tag.getStringOr("Name", "");
        BlockDescriptor base = descriptorOfText(name); // validates id shape + caps
        CompoundTag properties = tag.getCompound("Properties").orElse(null);
        if (properties == null || properties.isEmpty()) {
            return base;
        }
        List<String> keys = new ArrayList<>(properties.keySet());
        keys.sort(null); // canonical order; BlockDescriptor.of normalizes anyway
        String[] pairs = new String[keys.size() * 2];
        for (int i = 0; i < keys.size(); i++) {
            pairs[i * 2] = keys.get(i);
            pairs[i * 2 + 1] = properties.getStringOr(keys.get(i), "");
        }
        return BlockDescriptor.of(base.name(), pairs);
    }

    /**
     * Unsigned varint read (sponge v3 palette data, §20.7 format spec).
     * {@code cursor} advances past the varint; truncation, over-long
     * encodings, and values that overflow the non-negative int range are
     * all E_MALFORMED.
     */
    static int readVarint(byte[] data, int[] cursor) throws DeltaException {
        int result = 0;
        int shift = 0;
        while (true) {
            if (cursor[0] >= data.length) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "varint runs past the end of the palette data");
            }
            int b = data[cursor[0]++] & 0xFF;
            result |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                break;
            }
            shift += 7;
            if (shift > 28) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "varint longer than five bytes in the palette data");
            }
        }
        if (result < 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "varint index overflows the non-negative range");
        }
        return result;
    }

    /** Unsigned varint write; palette indices are non-negative by construction. */
    static void writeVarint(int value, ByteArrayOutputStream out) {
        int v = value;
        while (true) {
            int b = v & 0x7F;
            v >>>= 7;
            if (v == 0) {
                out.write(b);
                return;
            }
            out.write(b | 0x80);
        }
    }

    /**
     * 3-int position triple accepted as an int array or a ListTag (the
     * community tools vary; vanilla writes ListTags). Typed on every step.
     */
    static int[] readPosTriple(CompoundTag tag, String key) throws DeltaException {
        java.util.Optional<int[]> intArray = tag.getIntArray(key);
        if (intArray.isPresent()) {
            int[] values = intArray.get();
            if (values.length != 3) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        key + " must hold 3 ints, got " + values.length);
            }
            return values;
        }
        if (tag.get(key) instanceof ListTag list) {
            if (list.size() != 3) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        key + " must hold 3 ints, got " + list.size());
            }
            return new int[] {list.getIntOr(0, 0), list.getIntOr(1, 0), list.getIntOr(2, 0)};
        }
        throw new DeltaException(ErrorCode.E_MALFORMED, key + " is not an int triple");
    }

    /** 16-bit-per-axis packing for in-range local coordinates (dims ≤ 65535). */
    static long packLocal(int lx, int ly, int lz) {
        return ((long) ly << 32) | ((long) lz << 16) | lx;
    }

    static int unpackX(long packed) {
        return (int) (packed & 0xFFFFL);
    }

    static int unpackY(long packed) {
        return (int) (packed >> 32 & 0xFFFFL);
    }

    static int unpackZ(long packed) {
        return (int) (packed >> 16 & 0xFFFFL);
    }

    /** Free-form string bound check (§20.7 string lengths). */
    static String checkedString(String value, String what) throws DeltaException {
        if (value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_FILE_STRING_BYTES) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "schematic " + what + " exceeds " + MAX_FILE_STRING_BYTES + " bytes (§20.7)");
        }
        return value;
    }
}
