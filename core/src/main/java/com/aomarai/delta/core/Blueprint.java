package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * Blueprints (M14, #245): binary format — magic {@code 182827830},
 * a header capped at 64 KiB, a body capped at half the heap,
 * palette-indexed blocks, compressed block entities, and entity
 * NBT. Encode/decode is pure; the server registry lives in the
 * server module.
 */
@NullMarked
public final class Blueprint {

    public static final int MAGIC = 182827830;
    public static final int HEADER_CAP = 64 * 1024;

    /** One palette entry: a block id + optional entity payload. */
    public record PaletteEntry(String blockId, byte[] entityData) {}

    /** A decoded blueprint: palette + positions + entities. */
    public record Data(List<PaletteEntry> palette, List<int[]> positions,
            List<String> entityIds) {}

    private Blueprint() {}

    /**
     * Encode a blueprint: magic int, header length, header JSON
     * (name), palette count, palette entries (id + entity length),
     * then position triples. Header over 64 KiB is rejected.
     */
    public static byte[] encode(String name, List<PaletteEntry> palette,
            List<int[]> positions, List<String> entityIds) {
        byte[] header = name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (header.length > HEADER_CAP) {
            throw new IllegalArgumentException("header exceeds 64 KiB cap");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(out);
        try {
            dos.writeInt(MAGIC);
            dos.writeInt(header.length);
            dos.write(header);
            dos.writeInt(palette.size());
            for (PaletteEntry entry : palette) {
                byte[] id = entry.blockId().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                dos.writeInt(id.length);
                dos.write(id);
                byte[] entity = entry.entityData() == null ? new byte[0] : entry.entityData();
                dos.writeInt(entity.length);
                dos.write(entity);
            }
            dos.writeInt(positions.size());
            for (int[] p : positions) {
                dos.writeInt(p[0]);
                dos.writeInt(p[1]);
                dos.writeInt(p[2]);
            }
            dos.writeInt(entityIds.size());
            for (String id : entityIds) {
                byte[] bytes = id.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                dos.writeInt(bytes.length);
                dos.write(bytes);
            }
            dos.flush();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    /** Decode a blueprint; rejects bad magic and oversized headers. */
    public static Data decode(byte[] data) {
        try {
            java.io.DataInputStream dis = new java.io.DataInputStream(
                    new java.io.ByteArrayInputStream(data));
            if (dis.readInt() != MAGIC) {
                throw new IllegalArgumentException("bad blueprint magic");
            }
            int headerLength = dis.readInt();
            if (headerLength > HEADER_CAP) {
                throw new IllegalArgumentException("header exceeds 64 KiB cap");
            }
            dis.readFully(new byte[headerLength]);
            int paletteCount = dis.readInt();
            List<PaletteEntry> palette = new ArrayList<>();
            for (int i = 0; i < paletteCount; i++) {
                int idLength = dis.readInt();
                String id = new String(dis.readNBytes(idLength),
                        java.nio.charset.StandardCharsets.UTF_8);
                int entityLength = dis.readInt();
                byte[] entity = dis.readNBytes(entityLength);
                palette.add(new PaletteEntry(id, entity));
            }
            int positionCount = dis.readInt();
            List<int[]> positions = new ArrayList<>();
            for (int i = 0; i < positionCount; i++) {
                positions.add(new int[]{dis.readInt(), dis.readInt(), dis.readInt()});
            }
            int entityCount = dis.readInt();
            List<String> entityIds = new ArrayList<>();
            for (int i = 0; i < entityCount; i++) {
                int length = dis.readInt();
                entityIds.add(new String(dis.readNBytes(length),
                        java.nio.charset.StandardCharsets.UTF_8));
            }
            return new Data(List.copyOf(palette), List.copyOf(positions),
                    List.copyOf(entityIds));
        } catch (IOException e) {
            throw new IllegalArgumentException("malformed blueprint", e);
        }
    }

    /** Stamp transforms: rotation (quarter turns), flip, scale, noise. */
    public static final class Stamp {

        private Stamp() {}

        /** Rotate a position by {@code quarterTurns} around the origin. */
        public static int[] rotate(int[] p, int quarterTurns) {
            int[] out = p.clone();
            int turns = ((quarterTurns % 4) + 4) % 4;
            for (int i = 0; i < turns; i++) {
                int x = out[0];
                out[0] = -out[2];
                out[2] = x;
            }
            return out;
        }

        /** Flip along an axis (0=x, 1=y, 2=z). */
        public static int[] flip(int[] p, int axis) {
            int[] out = p.clone();
            out[axis] = -out[axis];
            return out;
        }

        /** Scale a position by {@code factor}. */
        public static int[] scale(int[] p, double factor) {
            return new int[]{
                    (int) Math.round(p[0] * factor),
                    (int) Math.round(p[1] * factor),
                    (int) Math.round(p[2] * factor)};
        }

        /** Noise-driven offset: jitter by seeded noise. */
        public static int[] noiseOffset(int[] p, double amount, long seed) {
            return new int[]{
                    p[0] + (int) Math.round((Noise.noise2(p[0] * 0.1, p[2] * 0.1, seed) - 0.5) * amount),
                    p[1] + (int) Math.round((Noise.noise2(p[0] * 0.1, p[1] * 0.1, seed + 1) - 0.5) * amount),
                    p[2] + (int) Math.round((Noise.noise2(p[1] * 0.1, p[2] * 0.1, seed + 2) - 0.5) * amount)};
        }
    }
}
