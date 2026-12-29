package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * A compressed block entity payload, as carried inside a
 * {@link BlockBuffer}: the uncompressed size, the compression dictionary
 * id (0 = none — Delta's own codec uses no dictionary), and the compressed
 * bytes. Validation is hard rule 4: the declared size is checked before
 * any allocation, and decompression is gated by a
 * {@link DecompressionBudget} so a hostile payload cannot exhaust the
 * server.
 */
@NullMarked
public record CompressedBlockEntity(int originalSize, byte compressionDict, byte[] compressed) {

    /** Hard cap on a single decompressed block entity (origin: observed 100M limit). */
    public static final int HARD_DECOMPRESS_LIMIT = 100_000_000;

    public CompressedBlockEntity {
        if (originalSize <= 0) {
            throw new IllegalArgumentException("originalSize must be > 0");
        }
        if (originalSize > HARD_DECOMPRESS_LIMIT) {
            throw new IllegalArgumentException(
                    "originalSize exceeds hard decompress limit: " + originalSize);
        }
        if (compressionDict != 0) {
            throw new IllegalArgumentException("unknown compression dictionary: " + compressionDict);
        }
        if (compressed == null) {
            throw new IllegalArgumentException("compressed payload must not be null");
        }
    }

    /** True when this payload fits the budget; checked before decompression. */
    public boolean fitsBudget(DecompressionBudget budget) {
        return budget.canSpend(originalSize);
    }
}
