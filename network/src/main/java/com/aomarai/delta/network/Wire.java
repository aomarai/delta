package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import net.minecraft.network.FriendlyByteBuf;

/**
 * Shared wire primitives (§6.3): bounded reads that enforce the message
 * caps before any allocation (§hard rule 4) and ordinal-checked enum reads.
 * Hostile input fails fast with typed {@link DeltaException}s instead of
 * huge allocations or raw index-out-of-bounds crashes.
 */
final class Wire {

    private Wire() {}

    /**
     * Reads a varint-length-prefixed byte array, rejecting any declared
     * length outside {@code [0, maxBytes]} before allocating.
     *
     * @throws DeltaException {@link ErrorCode#E_TOO_LARGE} when the declared
     *         length is negative or exceeds the cap
     */
    static byte[] readBoundedByteArray(FriendlyByteBuf buf, int maxBytes) {
        int length = buf.readVarInt();
        if (length < 0 || length > maxBytes) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "declared byte-array length " + length + " exceeds cap " + maxBytes);
        }
        byte[] bytes = new byte[length];
        buf.readBytes(bytes);
        return bytes;
    }

    /** Writes an enum as its ordinal (wire order = declaration order). */
    static void writeEnum(FriendlyByteBuf buf, Enum<?> value) {
        buf.writeVarInt(value.ordinal());
    }

    /**
     * Reads an enum by ordinal from a caller-cached constants array —
     * {@code getEnumConstants()} clones defensively per call, and the
     * decode path must not pay that per packet (AGENTS.md L74). Rejects
     * values outside the declaration range instead of throwing
     * {@code ArrayIndexOutOfBoundsException}.
     *
     * @throws DeltaException {@link ErrorCode#E_MALFORMED} for unknown
     *         ordinals
     */
    static <E extends Enum<E>> E readEnum(FriendlyByteBuf buf, E[] constants) {
        int ordinal = buf.readVarInt();
        if (ordinal < 0 || ordinal >= constants.length) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "unknown " + constants.getClass().getComponentType().getSimpleName()
                            + " ordinal " + ordinal);
        }
        return constants[ordinal];
    }
}
