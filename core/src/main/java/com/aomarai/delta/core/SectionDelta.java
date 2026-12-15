package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import org.jspecify.annotations.NullMarked;

/**
 * One 16x16x16 section of a patch: the canonical per-section sparse delta
 * with a local palette (ADR-02, §20.3). Local index 0 is the reserved KEEP
 * entry (leave the existing block unchanged), distinct from any palette entry
 * meaning air (§20.2). Local indices 1..n-1 map through {@code
 * localToDescriptor} into the patch-level descriptor table.
 *
 * <p>The encoding (UNIFORM, MASKED_UNIFORM, SPARSE, DENSE, RLE) is chosen by
 * the encoder: every candidate's serialized size is computed and the smallest
 * wins, with ties broken toward the cheapest-to-decode encoding. Bodies are
 * encoded eagerly at construction; {@link #MAX_BODY_BYTES} is enforced before
 * any body allocation is accepted.
 *
 * <p>Immutable once constructed. Not thread-safe for mutation (none exists);
 * safe to read from any thread after safe publication.
 */
@NullMarked
public final class SectionDelta {

    /** 16x16x16 positions per section. */
    public static final int SECTION_VOLUME = 16 * 16 * 16;

    /** Reserved local index: leave the existing block unchanged (§20.2). */
    public static final int KEEP = 0;

    /** Upper bound on one section body, enforced before allocation (§20.1). */
    public static final int MAX_BODY_BYTES = 64 * 1024;

    /** Section body encodings (§20.3), ordered by decode-cheapness for ties. */
    public enum Encoding {
        UNIFORM, RLE, SPARSE, MASKED_UNIFORM, DENSE
    }

    private final int sectionX;
    private final int sectionY;
    private final int sectionZ;
    private final int[] localStates;
    private final int[] localToDescriptor;
    private final Encoding encoding;
    private final byte[] body;

    /**
     * Builds a section delta.
     *
     * @param localStates 4096 local indices; {@link #KEEP} (0) means unchanged
     * @param localToDescriptor local index -> patch descriptor-table index;
     *     entry 0 must be -1 (KEEP has no descriptor), entries 1..n-1 must be
     *     >= 0
     * @throws DeltaException E_MALFORMED on invalid shapes/ranges, E_TOO_LARGE
     *     if the encoded body would exceed {@link #MAX_BODY_BYTES}
     */
    public SectionDelta(int sectionX, int sectionY, int sectionZ, int[] localStates,
            int[] localToDescriptor) {
        if (localStates.length != SECTION_VOLUME) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "section states must have " + SECTION_VOLUME + " entries: " + localStates.length);
        }
        if (localToDescriptor.length < 1 || localToDescriptor[0] != -1) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "local palette must reserve entry 0 for KEEP");
        }
        for (int i = 1; i < localToDescriptor.length; i++) {
            if (localToDescriptor[i] < 0) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "local palette entry " + i + " has no descriptor");
            }
        }
        for (int i = 0; i < localStates.length; i++) {
            int s = localStates[i];
            if (s < 0 || s >= localToDescriptor.length) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "state " + s + " outside local palette at position " + i);
            }
        }
        this.sectionX = sectionX;
        this.sectionY = sectionY;
        this.sectionZ = sectionZ;
        this.localStates = localStates.clone();
        this.localToDescriptor = localToDescriptor.clone();
        this.encoding = chooseEncoding(this.localStates, this.localToDescriptor.length);
        this.body = encodeBody(this.encoding, this.localStates, this.localToDescriptor.length);
    }

    /**
     * Builds a section delta from descriptor-table references (-1 = KEEP),
     * assigning local indices in first-seen order (deterministic).
     */
    public static SectionDelta fromDescriptorRefs(int sectionX, int sectionY, int sectionZ,
            int[] descriptorRefs) {
        if (descriptorRefs.length != SECTION_VOLUME) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "descriptor refs must have " + SECTION_VOLUME + " entries");
        }
        int[] localToDescriptor = new int[] {-1};
        int[] localStates = new int[SECTION_VOLUME];
        for (int i = 0; i < descriptorRefs.length; i++) {
            int ref = descriptorRefs[i];
            if (ref == -1) {
                localStates[i] = KEEP;
                continue;
            }
            int local = -1;
            for (int j = 1; j < localToDescriptor.length; j++) {
                if (localToDescriptor[j] == ref) {
                    local = j;
                    break;
                }
            }
            if (local == -1) {
                local = localToDescriptor.length;
                int[] grown = new int[local + 1];
                System.arraycopy(localToDescriptor, 0, grown, 0, localToDescriptor.length);
                grown[local] = ref;
                localToDescriptor = grown;
            }
            localStates[i] = local;
        }
        return new SectionDelta(sectionX, sectionY, sectionZ, localStates, localToDescriptor);
    }

    public int sectionX() {
        return sectionX;
    }

    public int sectionY() {
        return sectionY;
    }

    public int sectionZ() {
        return sectionZ;
    }

    /** Copy of the 4096 local indices. */
    public int[] states() {
        return localStates.clone();
    }

    /**
     * Number of cells that are not {@link #KEEP} (§20.6 step-4 cost
     * estimate, #136) — allocation-free, unlike a {@link #states()} clone.
     */
    public int countChanged() {
        int count = 0;
        for (int state : localStates) {
            if (state != KEEP) {
                count++;
            }
        }
        return count;
    }

    /** Copy of local index -> descriptor-table refs; entry 0 is -1 (KEEP). */
    public int[] localToDescriptor() {
        return localToDescriptor.clone();
    }

    public Encoding encoding() {
        return encoding;
    }

    /** Copy of the encoded body. */
    public byte[] body() {
        return body.clone();
    }

    // Package-private raw accessors for Patch: no defensive clones in the
    // validation, write and invert loops (arrays are never handed out or
    // mutated; mirrors BlockDescriptor.rawPropertyKeys).
    int[] rawStates() {
        return localStates;
    }

    int[] rawLocalToDescriptor() {
        return localToDescriptor;
    }

    byte[] rawBody() {
        return body;
    }

    /** True when every position is KEEP. */
    public boolean isAllKeep() {
        for (int s : localStates) {
            if (s != KEEP) {
                return false;
            }
        }
        return true;
    }

    // --- encoding selection and codecs (package-private for Patch) ---

    /**
     * Hoisted {@code Encoding.values()}: the JDK allocates a fresh array
     * per call. Private and reached only through the indexed accessors —
     * handing the shared array to package code would let any caller
     * rewrite an entry and silently change how every later patch decodes.
     */
    private static final Encoding[] ENCODING_VALUES = Encoding.values();

    /** Number of declared encodings — the decode-cheap order is contract. */
    static int encodingCount() {
        return ENCODING_VALUES.length;
    }

    /** The encoding at the given ordinal; never exposes or mutates the array. */
    static Encoding encodingAt(int ordinal) {
        return ENCODING_VALUES[ordinal];
    }

    static Encoding chooseEncoding(int[] states, int localSize) {
        // RLE/SPARSE/DENSE are always encodable, so at least one candidate
        // exists; track the winning ordinal to keep the result non-null.
        int bestOrdinal = -1;
        int bestSize = Integer.MAX_VALUE;
        int count = encodingCount(); // ENCODING_VALUES is in decode-cheap order
        for (int i = 0; i < count; i++) {
            Encoding candidate = encodingAt(i);
            if (!isEncodable(candidate, states, localSize)) {
                continue;
            }
            int size = bodySize(candidate, states, localSize);
            if (size < bestSize) {
                bestSize = size;
                bestOrdinal = i;
            }
        }
        return encodingAt(bestOrdinal);
    }

    private static boolean isEncodable(Encoding e, int[] states, int localSize) {
        switch (e) {
            case UNIFORM: {
                int first = states[0];
                for (int s : states) {
                    if (s != first) {
                        return false;
                    }
                }
                return true;
            }
            case MASKED_UNIFORM: {
                int uniform = -1;
                for (int s : states) {
                    if (s == KEEP) {
                        continue;
                    }
                    if (uniform == -1) {
                        uniform = s;
                    } else if (s != uniform) {
                        return false;
                    }
                }
                // A single non-KEEP value masked into place; all-KEEP is
                // UNIFORM(0), cheaper.
                return uniform != -1 && uniform != KEEP;
            }
            case DENSE:
                // A one-entry palette has nothing to pack; leave it to
                // UNIFORM/SPARSE/RLE.
                return localSize >= 2;
            default:
                return true; // SPARSE, RLE always encodable
        }
    }

    static int bodySize(Encoding e, int[] states, int localSize) {
        switch (e) {
            case UNIFORM:
                return varintLen(states[0]);
            case MASKED_UNIFORM:
                return 512 + varintLen(maskUniformValue(states));
            case SPARSE: {
                int size = 0;
                int count = 0;
                for (int i = 0; i < states.length; i++) {
                    if (states[i] != KEEP) {
                        count++;
                        size += varintLen(i) + varintLen(states[i]);
                    }
                }
                return varintLen(count) + size;
            }
            case DENSE: {
                int bits = bitsPerEntry(localSize);
                return (SECTION_VOLUME * bits + 7) / 8;
            }
            case RLE: {
                int size = 0;
                int runs = 1;
                int runLen = 1;
                for (int i = 1; i < states.length; i++) {
                    if (states[i] == states[i - 1]) {
                        runLen++;
                    } else {
                        size += varintLen(states[i - 1]) + varintLen(runLen);
                        runs++;
                        runLen = 1;
                    }
                }
                size += varintLen(states[states.length - 1]) + varintLen(runLen);
                return varintLen(runs) + size;
            }
            default:
                throw new DeltaException(ErrorCode.E_MALFORMED, "unknown encoding " + e);
        }
    }

    static byte[] encodeBody(Encoding e, int[] states, int localSize) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(bodySize(e, states, localSize));
        switch (e) {
            case UNIFORM:
                FormatIO.writeVarint(out, states[0]);
                break;
            case MASKED_UNIFORM: {
                byte[] mask = new byte[512];
                int uniform = maskUniformValue(states);
                for (int i = 0; i < states.length; i++) {
                    if (states[i] == uniform) {
                        mask[i >>> 3] |= 1 << (i & 7);
                    }
                }
                out.write(mask, 0, mask.length);
                FormatIO.writeVarint(out, uniform);
                break;
            }
            case SPARSE: {
                int count = 0;
                for (int s : states) {
                    if (s != KEEP) {
                        count++;
                    }
                }
                FormatIO.writeVarint(out, count);
                for (int i = 0; i < states.length; i++) {
                    if (states[i] != KEEP) {
                        FormatIO.writeVarint(out, i);
                        FormatIO.writeVarint(out, states[i]);
                    }
                }
                break;
            }
            case DENSE: {
                int bits = bitsPerEntry(localSize);
                int byteLen = (SECTION_VOLUME * bits + 7) / 8;
                // LSB-first bit packing, entries in linear order.
                byte[] packed = new byte[byteLen];
                int bitPos = 0;
                for (int i = 0; i < SECTION_VOLUME; i++) {
                    int value = states[i];
                    for (int b = 0; b < bits; b++) {
                        if (((value >>> b) & 1) != 0) {
                            int byteIndex = bitPos >>> 3;
                            packed[byteIndex] = (byte) ((packed[byteIndex] & 0xFF)
                                    | (1 << (bitPos & 7)));
                        }
                        bitPos++;
                    }
                }
                out.write(packed, 0, packed.length);
                break;
            }
            case RLE: {
                int runs = 1;
                for (int i = 1; i < states.length; i++) {
                    if (states[i] != states[i - 1]) {
                        runs++;
                    }
                }
                FormatIO.writeVarint(out, runs);
                int runLen = 1;
                for (int i = 1; i <= states.length; i++) {
                    if (i == states.length || states[i] != states[i - 1]) {
                        FormatIO.writeVarint(out, states[i - 1]);
                        FormatIO.writeVarint(out, runLen);
                        runLen = 1;
                    } else {
                        runLen++;
                    }
                }
                break;
            }
            default:
                throw new DeltaException(ErrorCode.E_MALFORMED, "unknown encoding " + e);
        }
        if (out.size() > MAX_BODY_BYTES) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "section body exceeds cap " + MAX_BODY_BYTES + ": " + out.size());
        }
        return out.toByteArray();
    }

    /**
     * Decodes states from a body. Validates every declared count and index
     * against hard limits and the body length before use (§20.1).
     */
    static int[] decodeStates(Encoding e, byte[] body, int localSize) {
        FormatIO.Cursor c = new FormatIO.Cursor(body);
        int[] states = new int[SECTION_VOLUME];
        switch (e) {
            case UNIFORM: {
                int index = c.readVarint();
                checkIndex(index, localSize, "uniform");
                java.util.Arrays.fill(states, index);
                break;
            }
            case MASKED_UNIFORM: {
                c.skip(512);
                for (int i = 0; i < SECTION_VOLUME; i++) {
                    boolean set = (body[i >>> 3] & (1 << (i & 7))) != 0;
                    states[i] = set ? -2 : KEEP; // resolved below
                }
                int uniform = c.readVarint();
                checkIndex(uniform, localSize, "masked-uniform");
                for (int i = 0; i < SECTION_VOLUME; i++) {
                    if (states[i] == -2) {
                        states[i] = uniform;
                    }
                }
                break;
            }
            case SPARSE: {
                int count = c.readVarint();
                if (count > SECTION_VOLUME) {
                    throw new DeltaException(ErrorCode.E_TOO_LARGE,
                            "sparse count exceeds section volume: " + count);
                }
                for (int n = 0; n < count; n++) {
                    int pos = c.readVarint();
                    int index = c.readVarint();
                    if (pos >= SECTION_VOLUME) {
                        throw new DeltaException(ErrorCode.E_MALFORMED,
                                "sparse position out of range: " + pos);
                    }
                    checkIndex(index, localSize, "sparse");
                    states[pos] = index;
                }
                break;
            }
            case DENSE: {
                int bits = bitsPerEntry(localSize);
                int byteLen = (SECTION_VOLUME * bits + 7) / 8;
                c.skip(byteLen);
                if (bits == 0) {
                    java.util.Arrays.fill(states, 0);
                    break;
                }
                int bitPos = 0;
                for (int i = 0; i < SECTION_VOLUME; i++) {
                    int value = 0;
                    for (int b = 0; b < bits; b++) {
                        if ((body[bitPos >>> 3] & (1 << (bitPos & 7))) != 0) {
                            value |= 1 << b;
                        }
                        bitPos++;
                    }
                    checkIndex(value, localSize, "dense");
                    states[i] = value;
                }
                break;
            }
            case RLE: {
                int runs = c.readVarint();
                if (runs > SECTION_VOLUME) {
                    throw new DeltaException(ErrorCode.E_TOO_LARGE,
                            "run count exceeds section volume: " + runs);
                }
                int pos = 0;
                for (int n = 0; n < runs; n++) {
                    int index = c.readVarint();
                    int runLen = c.readVarint();
                    checkIndex(index, localSize, "rle");
                    if (runLen < 1 || pos + runLen > SECTION_VOLUME) {
                        throw new DeltaException(ErrorCode.E_MALFORMED,
                                "rle run length out of range: " + runLen);
                    }
                    for (int k = 0; k < runLen; k++) {
                        states[pos + k] = index;
                    }
                    pos += runLen;
                }
                if (pos != SECTION_VOLUME) {
                    throw new DeltaException(ErrorCode.E_MALFORMED,
                            "rle runs cover " + pos + " of " + SECTION_VOLUME);
                }
                break;
            }
            default:
                throw new DeltaException(ErrorCode.E_MALFORMED, "unknown encoding " + e);
        }
        if (!c.atEnd()) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "trailing bytes in section body");
        }
        return states;
    }

    /** The unique non-KEEP value of a MASKED_UNIFORM section. */
    private static int maskUniformValue(int[] states) {
        for (int s : states) {
            if (s != KEEP) {
                return s;
            }
        }
        return KEEP;
    }

    private static void checkIndex(int index, int localSize, String what) {
        if (index < 0 || index >= localSize) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    what + " index " + index + " outside local palette of " + localSize);
        }
    }

    static int bitsPerEntry(int localSize) {
        if (localSize <= 1) {
            return 0;
        }
        return 32 - Integer.numberOfLeadingZeros(localSize - 1);
    }

    private static int varintLen(int value) {
        int len = 1;
        int v = value;
        while ((v & ~0x7F) != 0) {
            len++;
            v >>>= 7;
        }
        return len;
    }
}
