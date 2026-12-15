package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * <p>Transforms (§21.6): translate, rotate (multiples of 90° about the
 * vertical axis) and mirror are exact integer bijections on positions,
 * verified invertible by property law (§11: "rotate four times is
 * identity"). The descriptor table passes through unchanged —
 * orientation-aware state rewriting is an apply-time concern (§21.6
 * block-states column).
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
            int[] local = s.rawLocalToDescriptor();
            boolean[] used = new boolean[local.length];
            for (int ref : local) {
                if (ref >= descriptorTable.length) {
                    throw new DeltaException(ErrorCode.E_MALFORMED,
                            "section references descriptor " + ref + " outside table of "
                                    + descriptorTable.length);
                }
            }
            for (int st : s.rawStates()) {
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
        int[] states = s.rawStates();
        int[] local = s.rawLocalToDescriptor();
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
        writeBody(body);
        return FormatIO.withCrcFooter(body.toByteArray());
    }

    /**
     * Writes the §20.3 body — header, descriptor table, sections — to
     * {@code out}. Package-visible so {@link PatchHash} can stream the
     * same bytes through a digest without materializing the payload; the
     * golden fixtures pin the resulting {@link #serialize()} bytes.
     */
    void writeBody(ByteArrayOutputStream out) {
        FormatIO.writeInt(out, MAGIC);
        FormatIO.writeInt(out, FORMAT_VERSION);
        FormatIO.writeInt(out, 0); // flags: none defined in v1
        FormatIO.writeInt(out, 0); // data version: world-format independent
        FormatIO.writeInt(out, sections.length);
        FormatIO.writeInt(out, 0); // block-entity count: BE policy is M6
        FormatIO.writeInt(out, descriptorTable.length);
        FormatIO.writeInt(out, 0); // metadata length: deferred
        for (BlockDescriptor d : descriptorTable) {
            writeDescriptor(out, d);
        }
        for (SectionDelta s : sections) {
            writeSection(out, s);
        }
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
        int[] local = s.rawLocalToDescriptor();
        FormatIO.writeVarint(out, local.length);
        // Entry 0 is the reserved KEEP slot (implicitly -1 on the wire).
        for (int k = 1; k < local.length; k++) {
            FormatIO.writeVarint(out, local[k]);
        }
        byte[] bodyBytes = s.rawBody();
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
            if (encodingOrdinal < 0 || encodingOrdinal >= SectionDelta.encodingCount()) {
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
            int[] states = SectionDelta.decodeStates(
                    SectionDelta.encodingAt(encodingOrdinal), bodyBytes, localSize);
            sections[i] = new SectionDelta(x, y, z, states, localToDescriptor);
        }
        Patch patch = new Patch(table, sections);
        int checksum = c.readInt();
        if (!c.atEnd()) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "trailing bytes after patch");
        }
        if (FormatIO.crcOver(data, 0, data.length - 4) != checksum) {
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

    /**
     * Old-state data for one forward section: input to {@link #invert}.
     * Old states are only known at apply time (§8.1), so callers record
     * them as the edit writes.
     *
     * @param changedLocals ascending local indices in
     *     {@code [0, SECTION_VOLUME)} — a subset of the positions the
     *     forward section changes (non-KEEP)
     * @param oldDescriptors aligned with {@code changedLocals}: the
     *     descriptor each changed position held before the forward apply
     */
    public record OldStates(int[] changedLocals, BlockDescriptor[] oldDescriptors) {

        public OldStates {
            changedLocals = changedLocals.clone();
            oldDescriptors = oldDescriptors.clone();
        }

        @Override
        public int[] changedLocals() {
            return changedLocals.clone();
        }

        @Override
        public BlockDescriptor[] oldDescriptors() {
            return oldDescriptors.clone();
        }
    }

    /**
     * Builds the inverse of {@code forward} (§8.1, §4.1 step 4): the patch
     * that restores the old state at every position forward changes, so
     * applying it after forward restores the original world (AGENTS.md
     * property law: "apply(invert(p)) after apply(p) restores the
     * original").
     *
     * <p>Semantics: the inverse is non-KEEP exactly where forward is
     * non-KEEP, carrying the recorded old descriptor there. Sections whose
     * {@link OldStates} lists no changed locals produce no inverse section
     * (an all-KEEP section is the identity, §20.3). The descriptor table is
     * deduplicated in first-seen order across sections and section order
     * follows {@code forward}, so the result is deterministic (§21.9) and
     * canonical (enforced by the construction invariants).
     *
     * @param forward   the patch being inverted; its section order defines
     *                  the {@code oldStates} order
     * @param oldStates one entry per {@code forward} section, in section
     *                  order
     * @throws DeltaException E_MALFORMED on shape/range violations,
     *     E_TOO_LARGE if the deduplicated table exceeds {@link #MAX_DESCRIPTORS}
     */
    public static Patch invert(Patch forward, List<OldStates> oldStates) {
        SectionDelta[] fs = forward.sections;
        if (oldStates.size() != fs.length) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "oldStates has " + oldStates.size() + " entries, expected one per section: "
                            + fs.length);
        }
        HashMap<BlockDescriptor, Integer> index = new HashMap<>();
        ArrayList<BlockDescriptor> table = new ArrayList<>();
        ArrayList<SectionDelta> out = new ArrayList<>(fs.length);
        for (int s = 0; s < fs.length; s++) {
            SectionDelta f = fs[s];
            OldStates old = oldStates.get(s);
            int[] changed = old.changedLocals;
            BlockDescriptor[] olds = old.oldDescriptors;
            if (changed.length != olds.length) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "section " + s + ": changedLocals/oldDescriptors length mismatch: "
                                + changed.length + " vs " + olds.length);
            }
            if (changed.length == 0) {
                continue; // identity section: no inverse section (§20.3)
            }
            int[] states = f.rawStates();
            boolean[] forwardChanged = new boolean[SectionDelta.SECTION_VOLUME];
            for (int i = 0; i < states.length; i++) {
                forwardChanged[i] = states[i] != SectionDelta.KEEP;
            }
            int[] refs = new int[SectionDelta.SECTION_VOLUME];
            Arrays.fill(refs, -1);
            for (int k = 0; k < changed.length; k++) {
                int i = changed[k];
                if (i < 0 || i >= SectionDelta.SECTION_VOLUME) {
                    throw new DeltaException(ErrorCode.E_MALFORMED,
                            "section " + s + ": changed local " + i + " outside the section");
                }
                if (k > 0 && i <= changed[k - 1]) {
                    throw new DeltaException(ErrorCode.E_MALFORMED,
                            "section " + s + ": changedLocals must be strictly increasing: "
                                    + i + " after " + changed[k - 1]);
                }
                if (!forwardChanged[i]) {
                    throw new DeltaException(ErrorCode.E_MALFORMED,
                            "section " + s + ": position " + i + " is KEEP in the forward patch");
                }
                Integer idx = index.get(olds[k]);
                if (idx == null) {
                    idx = table.size();
                    index.put(olds[k], idx);
                    table.add(olds[k]);
                }
                refs[i] = idx;
            }
            out.add(SectionDelta.fromDescriptorRefs(f.sectionX(), f.sectionY(), f.sectionZ(),
                    refs));
        }
        return new Patch(table.toArray(new BlockDescriptor[0]), out.toArray(new SectionDelta[0]));
    }

    /** Axis perpendicular to a mirror plane (§21.6: "mirroring across any axis"). */
    public enum MirrorAxis {
        X, Y, Z
    }

    /**
     * Maps one global position and writes the result into {@code out[0..2]}.
     * Implementations must be exact integer bijections (§21.6) and must not
     * allocate per position (hard rule L74).
     */
    @FunctionalInterface
    private interface PositionRemap {
        void apply(long x, long y, long z, long[] out);
    }

    /**
     * Shared transform core (§21.6): forwards every non-KEEP position through
     * {@code remap} and regroups the results into canonical-form sections.
     * The descriptor table passes through unchanged; local palettes are
     * rebuilt in first-seen order and sections are re-sorted into (y, z, x)
     * order, so output is deterministic (§21.9). Two passes over the
     * positions (count, then fill) with a primitive open-addressed tally —
     * neither loop allocates per position (L74).
     *
     * @throws DeltaException E_TOO_LARGE if a transformed section coordinate
     *     leaves the int range (§20.1 caps are enforced before allocation)
     */
    private Patch remapped(PositionRemap remap) {
        long[] scratch = new long[3];
        SectionTally tally = new SectionTally();
        for (SectionDelta s : sections) {
            int[] states = s.rawStates();
            long baseX = s.sectionX() * 16L;
            long baseY = s.sectionY() * 16L;
            long baseZ = s.sectionZ() * 16L;
            for (int i = 0; i < states.length; i++) {
                if (states[i] == SectionDelta.KEEP) {
                    continue;
                }
                remap.apply(baseX + (i & 15), baseY + ((i >> 8) & 15),
                        baseZ + ((i >> 4) & 15), scratch);
                tally.increment(sectionCoord(scratch[0], s), sectionCoord(scratch[1], s),
                        sectionCoord(scratch[2], s));
            }
        }
        int[][] refsBySlot = new int[tally.capacity()][];
        for (int slot = 0; slot < refsBySlot.length; slot++) {
            if (tally.occupied(slot)) {
                int[] r = new int[SectionDelta.SECTION_VOLUME];
                Arrays.fill(r, -1);
                refsBySlot[slot] = r;
            }
        }
        for (SectionDelta s : sections) {
            int[] states = s.rawStates();
            int[] local = s.rawLocalToDescriptor();
            long baseX = s.sectionX() * 16L;
            long baseY = s.sectionY() * 16L;
            long baseZ = s.sectionZ() * 16L;
            for (int i = 0; i < states.length; i++) {
                if (states[i] == SectionDelta.KEEP) {
                    continue;
                }
                remap.apply(baseX + (i & 15), baseY + ((i >> 8) & 15),
                        baseZ + ((i >> 4) & 15), scratch);
                int slot = tally.slot(sectionCoord(scratch[0], s), sectionCoord(scratch[1], s),
                        sectionCoord(scratch[2], s));
                int destLocal = (int) (((scratch[1] & 15) << 8) | ((scratch[2] & 15) << 4)
                        | (scratch[0] & 15));
                refsBySlot[slot][destLocal] = local[states[i]];
            }
        }
        List<SectionDelta> out = new ArrayList<>(tally.count());
        for (int slot = 0; slot < refsBySlot.length; slot++) {
            if (refsBySlot[slot] != null) {
                out.add(SectionDelta.fromDescriptorRefs(tally.keyX(slot), tally.keyY(slot),
                        tally.keyZ(slot), refsBySlot[slot]));
            }
        }
        out.sort(Patch::compareCoords);
        return new Patch(descriptorTable, out.toArray(new SectionDelta[0]));
    }

    /**
     * Section coordinate of a transformed global position: exact
     * {@code floorDiv(global, 16)} (arithmetic shift — exact for negatives
     * too), range-checked against the int section space before the cast.
     */
    private static int sectionCoord(long global, SectionDelta src) {
        long sec = global >> 4;
        if (sec < Integer.MIN_VALUE || sec > Integer.MAX_VALUE) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "transformed position maps outside the int section range (source section "
                            + src.sectionX() + ", " + src.sectionY() + ", " + src.sectionZ()
                            + ")");
        }
        return (int) sec;
    }

    /**
     * Open-addressed counter keyed by section coordinates (x, y, z):
     * primitive arrays only, so transform inner loops never allocate
     * (L74). Linear probing; grows at a 3/4 load factor. Slot order is
     * arbitrary — canonical (y, z, x) ordering is applied by the caller
     * once the tally is final.
     */
    private static final class SectionTally {
        private int[] keyX = new int[16];
        private int[] keyY = new int[16];
        private int[] keyZ = new int[16];
        private int[] counts = new int[16];
        private int capacity = 16;
        private int mask = 15;
        private int count;

        void increment(int x, int y, int z) {
            int slot = slotFor(x, y, z);
            if (counts[slot] != 0) {
                counts[slot]++;
                return;
            }
            counts[slot] = 1;
            keyX[slot] = x;
            keyY[slot] = y;
            keyZ[slot] = z;
            count++;
            if (count * 4 >= capacity * 3) {
                grow();
            }
        }

        /** Slot of {@code (x, y, z)} in a final tally — stable across calls. */
        int slot(int x, int y, int z) {
            return slotFor(x, y, z);
        }

        boolean occupied(int slot) {
            return counts[slot] != 0;
        }

        int keyX(int slot) {
            return keyX[slot];
        }

        int keyY(int slot) {
            return keyY[slot];
        }

        int keyZ(int slot) {
            return keyZ[slot];
        }

        int capacity() {
            return capacity;
        }

        int count() {
            return count;
        }

        private int slotFor(int x, int y, int z) {
            int h = hash(x, y, z) & mask;
            while (counts[h] != 0 && !(keyX[h] == x && keyY[h] == y && keyZ[h] == z)) {
                h = (h + 1) & mask;
            }
            return h;
        }

        private void grow() {
            int[] oldKeyX = keyX;
            int[] oldKeyY = keyY;
            int[] oldKeyZ = keyZ;
            int[] oldCounts = counts;
            int oldCapacity = capacity;
            capacity <<= 1;
            mask = capacity - 1;
            keyX = new int[capacity];
            keyY = new int[capacity];
            keyZ = new int[capacity];
            counts = new int[capacity];
            count = 0;
            for (int s = 0; s < oldCapacity; s++) {
                if (oldCounts[s] != 0) {
                    int slot = slotFor(oldKeyX[s], oldKeyY[s], oldKeyZ[s]);
                    keyX[slot] = oldKeyX[s];
                    keyY[slot] = oldKeyY[s];
                    keyZ[slot] = oldKeyZ[s];
                    counts[slot] = oldCounts[s];
                    count++;
                }
            }
        }

        /** Deterministic mixer — no allocation, same keys always probe alike. */
        private static int hash(int x, int y, int z) {
            int h = x * 0x9E3779B1;
            h = Integer.rotateLeft(h, 7) ^ (y * 0x85EBCA77);
            h = Integer.rotateLeft(h, 11) ^ (z * 0xC2B2AE3D);
            return h ^ (h >>> 16);
        }
    }

    /**
     * Translates the whole patch by {@code (dx, dy, dz)} blocks (§21.6:
     * "translation. Each is an exact integer operation with no rounding").
     * Positions crossing section boundaries regroup into the sections they
     * land in; the descriptor table passes through unchanged.
     *
     * @throws DeltaException E_TOO_LARGE if a transformed section coordinate
     *     leaves the int range (§20.1 coordinate space)
     */
    public Patch translated(int dx, int dy, int dz) {
        return remapped((x, y, z, out) -> {
            out[0] = x + dx;
            out[1] = y + dy;
            out[2] = z + dz;
        });
    }

    /**
     * Rotates the whole patch about the vertical (Y) axis by
     * {@code quarterTurns} × 90° (§21.6: "rotation by multiples of 90
     * degrees about the vertical axis"). Right-handed about +Y: one quarter
     * turn maps {@code (x, z) → (z, −x)}. Values normalize modulo 4, so
     * negative turns rotate the other way.
     *
     * <p>Invertibility (§11: "rotate four times is identity"): four
     * quarter turns are the identity, verified by property law.
     *
     * @throws DeltaException E_TOO_LARGE if a transformed section coordinate
     *     leaves the int range (§20.1 coordinate space)
     */
    public Patch rotatedVertical(int quarterTurns) {
        switch (quarterTurns & 3) {
            case 0:
                return this;
            case 1:
                return remapped((x, y, z, out) -> {
                    out[0] = z;
                    out[1] = y;
                    out[2] = -x;
                });
            case 2:
                return remapped((x, y, z, out) -> {
                    out[0] = -x;
                    out[1] = y;
                    out[2] = -z;
                });
            default:
                return remapped((x, y, z, out) -> {
                    out[0] = -z;
                    out[1] = y;
                    out[2] = x;
                });
        }
    }

    /**
     * Mirrors the whole patch across the plane perpendicular to {@code axis}
     * through the world origin (§21.6: "mirroring across any axis"). Two
     * mirrors are the identity (§11 invertibility law).
     *
     * @throws DeltaException E_TOO_LARGE if a transformed section coordinate
     *     leaves the int range (§20.1 coordinate space)
     */
    public Patch mirrored(MirrorAxis axis) {
        switch (axis) {
            case X:
                return remapped((x, y, z, out) -> {
                    out[0] = -x;
                    out[1] = y;
                    out[2] = z;
                });
            case Y:
                return remapped((x, y, z, out) -> {
                    out[0] = x;
                    out[1] = -y;
                    out[2] = z;
                });
            default:
                return remapped((x, y, z, out) -> {
                    out[0] = x;
                    out[1] = y;
                    out[2] = -z;
                });
        }
    }
}
