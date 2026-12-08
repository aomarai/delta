package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.CRC32;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * A patch: the canonical, composable edit unit — an ordered set of section
 * deltas plus the patch-level descriptor table they reference (§20.2,
 * §20.3). Sections reference descriptor-table entries by index; local index 0
 * in every section is the reserved KEEP entry.
 *
 * <p>Canonical form invariants, enforced at construction:
 * <ul>
 *   <li>section coordinates are strictly increasing in (y, z, x) order
 *       (§21.1 stable iteration order),</li>
 *   <li>no section is all-KEEP (an empty patch is the identity),</li>
 *   <li>every local palette entry beyond KEEP is referenced by at least one
 *       state (canonical local palettes).</li>
 * </ul>
 *
 * <p>Composition (§21.4) overlays {@code b} on {@code a}: where {@code b} is
 * KEEP the result keeps {@code a}; otherwise {@code b} wins. Descriptor tables
 * unify deterministically (a's entries in order, then b's new entries in b's
 * order). Canonical form makes {@code compose(a, empty) == a} and
 * {@code compose(a, a) == a} byte-identical, and composition associative.
 *
 * <p>Serialization (§20.3 subset): magic {@code DLPT}, format version, flags,
 * data version, counts; descriptor table; section records with inline
 * length-prefixed bodies (§20.1 — no offset table, offsets are derivable);
 * CRC32 footer over everything before the checksum. Parse rejects unknown
 * magic, newer versions, CRC mismatch, hostile declared sizes (checked before
 * allocation, §20.1) and trailing bytes.
 */
@NullMarked
public final class Patch {

    /** ASCII "DLPT". */
    public static final int MAGIC = 0x444C5054;

    /** Format version of this layout (§20.1: version every artifact). */
    public static final int FORMAT_VERSION = 1;

    /** Hard cap on sections in one patch; ~4.3B blocks worst case (§20.12). */
    public static final int MAX_SECTIONS = 1 << 20;

    /** Hard cap on descriptor-table entries (§20.2, §20.12). */
    public static final int MAX_DESCRIPTORS = 65_536;

    private final BlockDescriptor[] descriptorTable;
    private final SectionDelta[] sections;

    private Patch(BlockDescriptor[] descriptorTable, SectionDelta[] sections) {
        if (descriptorTable.length > MAX_DESCRIPTORS) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "descriptor table exceeds cap " + MAX_DESCRIPTORS + ": " + descriptorTable.length);
        }
        if (sections.length > MAX_SECTIONS) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "section count exceeds cap " + MAX_SECTIONS + ": " + sections.length);
        }
        for (int i = 1; i < sections.length; i++) {
            if (compareCoords(sections[i - 1], sections[i]) >= 0) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "sections must be strictly increasing in (y, z, x) order");
            }
        }
        for (SectionDelta s : sections) {
            if (s.isAllKeep()) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "all-KEEP section at (" + s.sectionX() + ", " + s.sectionY() + ", "
                                + s.sectionZ() + ") — empty patches are the identity");
            }
            int[] local = s.localToDescriptor();
            boolean[] used = new boolean[local.length];
            for (int ref : local) {
                if (ref >= descriptorTable.length) {
                    throw new DeltaException(ErrorCode.E_MALFORMED,
                            "section references descriptor " + ref + " outside table of "
                                    + descriptorTable.length);
                }
            }
            for (int st : s.states()) {
                if (st != SectionDelta.KEEP) {
                    used[st] = true;
                }
            }
            for (int i = 1; i < local.length; i++) {
                if (!used[i]) {
                    throw new DeltaException(ErrorCode.E_MALFORMED,
                            "unused local palette entry " + i + " — canonical form required");
                }
            }
        }
        this.descriptorTable = descriptorTable.clone();
        this.sections = sections.clone();
    }

    /** Builds a patch; see class javadoc for canonical-form invariants. */
    public static Patch of(BlockDescriptor[] descriptorTable, List<SectionDelta> sections) {
        return new Patch(descriptorTable, sections.toArray(new SectionDelta[0]));
    }

    /** The empty patch — composition identity. */
    public static Patch empty() {
        return new Patch(new BlockDescriptor[0], new SectionDelta[0]);
    }

    /** Copy of the descriptor table. */
    public BlockDescriptor[] descriptorTable() {
        return descriptorTable.clone();
    }

    /** Copy of the section list, in (y, z, x) order. */
    public List<SectionDelta> sections() {
        return List.of(sections);
    }

    public boolean isEmpty() {
        return sections.length == 0;
    }

    private static int compareCoords(SectionDelta a, SectionDelta b) {
        if (a.sectionY() != b.sectionY()) {
            return Integer.compare(a.sectionY(), b.sectionY());
        }
        if (a.sectionZ() != b.sectionZ()) {
            return Integer.compare(a.sectionZ(), b.sectionZ());
        }
        return Integer.compare(a.sectionX(), b.sectionX());
    }

    /**
     * Composes {@code b} over {@code a} (§21.4): where {@code b} is KEEP the
     * result keeps {@code a}; otherwise {@code b} wins. Descriptor tables
     * unify deterministically; sections are merged in (y, z, x) order and
     * rebuilt in canonical form, so composition is associative and
     * {@code compose(p, empty()) == p} byte-for-byte.
     *
     * @throws DeltaException E_TOO_LARGE if the merged section count exceeds
     *     {@link #MAX_SECTIONS}
     */
    public static Patch compose(Patch a, Patch b) {
        List<BlockDescriptor> table = new ArrayList<>(Arrays.asList(a.descriptorTable));
        Map<BlockDescriptor, Integer> unifiedIndex = new HashMap<>();
        for (int i = 0; i < table.size(); i++) {
            unifiedIndex.put(table.get(i), i);
        }
        for (BlockDescriptor d : b.descriptorTable) {
            if (!unifiedIndex.containsKey(d)) {
                unifiedIndex.put(d, table.size());
                table.add(d);
            }
        }
        SectionDelta[] as = a.sections;
        SectionDelta[] bs = b.sections;
        List<SectionDelta> out = new ArrayList<>(Math.min(as.length + bs.length, MAX_SECTIONS));
        int i = 0;
        int j = 0;
        while (i < as.length || j < bs.length) {
            if (out.size() >= MAX_SECTIONS) {
                throw new DeltaException(ErrorCode.E_TOO_LARGE,
                        "composed patch exceeds section cap " + MAX_SECTIONS);
            }
            SectionDelta sec;
            int[] refsA = null;
            int[] refsB = null;
            if (j >= bs.length || (i < as.length && compareCoords(as[i], bs[j]) < 0)) {
                sec = as[i++];
                refsA = toDescriptorRefs(sec, null, a.descriptorTable);
            } else if (i >= as.length || compareCoords(as[i], bs[j]) > 0) {
                sec = bs[j++];
                refsB = toDescriptorRefs(sec, unifiedIndex, b.descriptorTable);
            } else {
                sec = as[i];
                refsA = toDescriptorRefs(as[i], null, a.descriptorTable);
                refsB = toDescriptorRefs(bs[j], unifiedIndex, b.descriptorTable);
                i++;
                j++;
            }
            int[] result = new int[SectionDelta.SECTION_VOLUME];
            for (int k = 0; k < result.length; k++) {
                int rb = refsB == null ? -1 : refsB[k];
                result[k] = rb != -1 ? rb : (refsA == null ? -1 : refsA[k]);
            }
            out.add(SectionDelta.fromDescriptorRefs(sec.sectionX(), sec.sectionY(),
                    sec.sectionZ(), result));
        }
        return new Patch(table.toArray(new BlockDescriptor[0]), out.toArray(new SectionDelta[0]));
    }

    /**
     * Descriptor-reference space: -1 = KEEP, otherwise an index into the
     * unified table. {@code remap} converts a-side refs (identity: a's table
     * occupies the first positions of the unified table) or b-side refs.
     */
    private static int[] toDescriptorRefs(SectionDelta s, @Nullable Map<BlockDescriptor, Integer> remap,
            BlockDescriptor[] table) {
        int[] states = s.states();
        int[] local = s.localToDescriptor();
        int[] refs = new int[states.length];
        for (int k = 0; k < states.length; k++) {
            if (states[k] == SectionDelta.KEEP) {
                refs[k] = -1;
                continue;
            }
            int idx = local[states[k]];
            refs[k] = remap == null ? idx : Objects.requireNonNull(remap.get(table[idx]),
                    "descriptor missing from unified table");
        }
        return refs;
    }

    /** Serializes to the §20.3 subset layout with a CRC32 footer. */
    public byte[] serialize() {
        ByteArrayOutputStream body = new ByteArrayOutputStream(
                64 + descriptorTable.length * 32 + sections.length * 64);
        FormatIO.writeInt(body, MAGIC);
        FormatIO.writeInt(body, FORMAT_VERSION);
        FormatIO.writeInt(body, 0); // flags: none defined in v1
        FormatIO.writeInt(body, 0); // data version: world-format independent
        FormatIO.writeInt(body, sections.length);
        FormatIO.writeInt(body, 0); // block-entity count: BE policy is M6
        FormatIO.writeInt(body, descriptorTable.length);
        FormatIO.writeInt(body, 0); // metadata length: deferred
        for (BlockDescriptor d : descriptorTable) {
            writeDescriptor(body, d);
        }
        for (SectionDelta s : sections) {
            writeSection(body, s);
        }
        byte[] payload = body.toByteArray();
        CRC32 crc = new CRC32();
        crc.update(payload);
        int checksum = (int) crc.getValue();
        byte[] result = new byte[payload.length + 4];
        System.arraycopy(payload, 0, result, 0, payload.length);
        result[payload.length] = (byte) (checksum >>> 24);
        result[payload.length + 1] = (byte) (checksum >>> 16);
        result[payload.length + 2] = (byte) (checksum >>> 8);
        result[payload.length + 3] = (byte) checksum;
        return result;
    }

    private static void writeDescriptor(ByteArrayOutputStream out, BlockDescriptor d) {
        byte[] name = d.name().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        FormatIO.writeVarint(out, name.length);
        out.write(name, 0, name.length);
        FormatIO.writeVarint(out, d.propertyCount());
        for (int p = 0; p < d.propertyCount(); p++) {
            byte[] k = d.rawPropertyKeys()[p].getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] v = d.rawPropertyValues()[p].getBytes(java.nio.charset.StandardCharsets.UTF_8);
            FormatIO.writeVarint(out, k.length);
            out.write(k, 0, k.length);
            FormatIO.writeVarint(out, v.length);
            out.write(v, 0, v.length);
        }
    }

    // The encoding ordinal is part of the versioned wire format (§20.1);
    // Encoding declaration order is contract and covered by round-trip tests.
    @SuppressWarnings("EnumOrdinal")
    private static void writeSection(ByteArrayOutputStream out, SectionDelta s) {
        FormatIO.writeInt(out, s.sectionX());
        FormatIO.writeInt(out, s.sectionY());
        FormatIO.writeInt(out, s.sectionZ());
        FormatIO.writeVarint(out, s.encoding().ordinal());
        int[] local = s.localToDescriptor();
        FormatIO.writeVarint(out, local.length);
        // Entry 0 is the reserved KEEP slot (implicitly -1 on the wire).
        for (int k = 1; k < local.length; k++) {
            FormatIO.writeVarint(out, local[k]);
        }
        byte[] bodyBytes = s.body();
        FormatIO.writeVarint(out, bodyBytes.length);
        out.write(bodyBytes, 0, bodyBytes.length);
    }

    /**
     * Parses a serialized patch. Hostile declared sizes are rejected against
     * hard caps before allocation (§20.1). Encodings are normalized to the
     * canonical choice during reconstruction, so re-serializing a parsed patch
     * yields identical bytes.
     *
     * @throws DeltaException E_MALFORMED on structural problems, E_TOO_LARGE
     *     on declared sizes beyond caps
     */
    public static Patch parse(byte[] data) {
        FormatIO.Cursor c = new FormatIO.Cursor(data);
        if (c.readInt() != MAGIC) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "unknown magic");
        }
        int version = c.readInt();
        if (version != FORMAT_VERSION) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "unsupported format version " + version);
        }
        if (c.readInt() != 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "unknown flags");
        }
        c.readInt(); // data version: reserved, world-format independent
        int sectionCount = c.readInt();
        if (sectionCount < 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "negative section count");
        }
        if (sectionCount > MAX_SECTIONS) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "declared section count exceeds cap " + MAX_SECTIONS);
        }
        if (c.readInt() != 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "block-entity payloads unsupported before M6");
        }
        int tableSize = c.readInt();
        if (tableSize < 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "negative descriptor table size");
        }
        if (tableSize > MAX_DESCRIPTORS) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "declared descriptor table exceeds cap " + MAX_DESCRIPTORS);
        }
        if (c.readInt() != 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "metadata unsupported in v1");
        }
        BlockDescriptor[] table = new BlockDescriptor[tableSize];
        for (int i = 0; i < tableSize; i++) {
            table[i] = readDescriptor(c);
        }
        SectionDelta[] sections = new SectionDelta[sectionCount];
        for (int i = 0; i < sectionCount; i++) {
            int x = c.readInt();
            int y = c.readInt();
            int z = c.readInt();
            int encodingOrdinal = c.readVarint();
            SectionDelta.Encoding[] encodings = SectionDelta.Encoding.values();
            if (encodingOrdinal < 0 || encodingOrdinal >= encodings.length) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "unknown section encoding " + encodingOrdinal);
            }
            int localSize = c.readVarint();
            if (localSize < 1 || localSize > SectionDelta.SECTION_VOLUME) {
                throw new DeltaException(ErrorCode.E_TOO_LARGE,
                        "declared local palette size out of range: " + localSize);
            }
            int[] localToDescriptor = new int[localSize];
            localToDescriptor[0] = -1;
            for (int k = 1; k < localSize; k++) {
                localToDescriptor[k] = c.readVarint();
            }
            int bodyLength = c.readVarint();
            if (bodyLength < 0 || bodyLength > SectionDelta.MAX_BODY_BYTES) {
                throw new DeltaException(ErrorCode.E_TOO_LARGE,
                        "declared section body exceeds cap " + SectionDelta.MAX_BODY_BYTES);
            }
            byte[] bodyBytes = c.readBytes(bodyLength);
            int[] states = SectionDelta.decodeStates(encodings[encodingOrdinal], bodyBytes,
                    localSize);
            sections[i] = new SectionDelta(x, y, z, states, localToDescriptor);
        }
        Patch patch = new Patch(table, sections);
        int checksum = c.readInt();
        if (!c.atEnd()) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "trailing bytes after patch");
        }
        CRC32 crc = new CRC32();
        crc.update(data, 0, data.length - 4);
        if ((int) crc.getValue() != checksum) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "checksum mismatch");
        }
        return patch;
    }

    private static BlockDescriptor readDescriptor(FormatIO.Cursor c) {
        String name = c.readString(BlockDescriptor.MAX_NAME_BYTES);
        int propCount = c.readVarint();
        if (propCount > BlockDescriptor.MAX_PROPERTIES) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "declared property count exceeds cap " + BlockDescriptor.MAX_PROPERTIES);
        }
        String[] pairs = new String[propCount * 2];
        for (int p = 0; p < propCount; p++) {
            pairs[2 * p] = c.readString(BlockDescriptor.MAX_PROPERTY_BYTES);
            pairs[2 * p + 1] = c.readString(BlockDescriptor.MAX_PROPERTY_BYTES);
        }
        return BlockDescriptor.of(name, pairs);
    }
}
