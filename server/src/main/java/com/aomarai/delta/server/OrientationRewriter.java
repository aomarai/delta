package com.aomarai.delta.server;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.TreeSet;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Re-tabulates a transformed clipboard (#135, §21.6): when a paste rotates
 * or mirrors, every descriptor in the patch's table must carry the
 * transformed orientation — a north-facing stair pasted after a 90° turn is
 * a west-facing stair, or the copy lies about the world.
 *
 * <p>Position and state transforms compose in the SAME order: the command
 * applies {@link Patch}'s position transforms rotation-then-mirror, and
 * this class applies {@link BlockState#rotate(Rotation)} then
 * {@link BlockState#mirror(Mirror)} per descriptor. The axis mapping is
 * bytecode-verified against MC 1.21.11 / NeoForge 21.11.48:
 * <ul>
 *   <li>core k=1 {@code (x,z)→(z,−x)} (N→W) ↔ {@link Rotation#COUNTERCLOCKWISE_90}
 *       ({@code Rotation.rotate(Direction)} → {@code getCounterClockWise}: N→W ✓);
 *       k=2 ↔ {@link Rotation#CLOCKWISE_180}; k=3 {@code (x,z)→(−z,x)} (N→E) ↔
 *       {@link Rotation#CLOCKWISE_90}.</li>
 *   <li>core X mirror ↔ {@link Mirror#FRONT_BACK}; core Z mirror ↔
 *       {@link Mirror#LEFT_RIGHT}. {@code Mirror.getRotation} applies
 *       CLOCKWISE_180 to Z-axis directions under LEFT_RIGHT and to X-axis
 *       directions under FRONT_BACK — so LEFT_RIGHT flips the Z axis
 *       (N↔S) and FRONT_BACK flips the X axis (E↔W), matching the core
 *       position maps exactly.</li>
 *   <li>core Y mirror: positions ONLY. MC exposes no vertical mirror — no
 *       standard block-orientation semantics exist for a y-flip, so the
 *       conservative stance (§21.6: never claim behavior that is not
 *       implemented) repositions without rewriting states, and no
 *       orientation expectation is reported.</li>
 * </ul>
 *
 * <p>Unimplemented-orientation reporting (§21.6, #135 acceptance): for a
 * non-minecraft descriptor, the block class hierarchy is walked (stopping
 * before {@link BlockBehaviour}, whose identity defaults apply) for declared
 * {@code rotate}/{@code mirror} overrides. A modded block that declares
 * neither is listed by name — the paste still happens (positions are exact;
 * the block just keeps its captured orientation), and the command surfaces
 * the capped list as a visible warning (§22.7 keys only). Vanilla blocks
 * are never listed. Detection is declaration-only ({@code getDeclaredMethod},
 * no invocation, no {@code setAccessible}) and runs once per distinct
 * modded descriptor at paste time.
 *
 * <p>Output canonical form: sections keep their coordinates and order (the
 * position transform already canonicalized them), each section's local
 * palette is rebuilt first-seen via {@link SectionDelta#fromDescriptorRefs},
 * and the new table dedups by descriptor equality — unused new-table entries
 * are legal (§20.3: the per-section local palettes are what must be
 * all-used). {@link BlockStateResolver#resolve} typed throws propagate
 * unchanged: a descriptor the registry can no longer name (mod removal
 * since the copy) rejects the paste with its code (§22.6), never a partial
 * rewrite.
 */
final class OrientationRewriter {

    /** The retabulated patch plus the sorted unimplemented-orientation names. */
    record Result(Patch patch, List<String> unimplemented) {}

    private OrientationRewriter() {}

    /**
     * Retabulates the patch for the given rotation and mirror. Callers
     * invoke this only when an orientation transform was requested; the
     * identity case (no rotation, no axis-level mirror — including a Y-only
     * mirror) returns the input patch and an empty list.
     *
     * @throws com.aomarai.delta.core.DeltaException when a table descriptor
     *     no longer resolves (typed code from the resolver)
     */
    @SuppressWarnings("deprecation")
    static Result retabulate(Patch patch, int quarterTurns, Patch.MirrorAxis mirrorAxis) {
        // BlockState.rotate(Rotation) carries a deprecated marker in MC
        // 1.21.11's BlockStateBase (batch-marked legacy helpers), but it is
        // the only public rotation API on the jar surface — no replacement
        // exists, and it is the call vanilla's own orientation code path
        // uses. mirror(Mirror) is not deprecated. Suppression scoped here.
        Rotation rotation = rotationOf(quarterTurns);
        Mirror mirror = mirrorOf(mirrorAxis);
        if (rotation == Rotation.NONE && mirror == Mirror.NONE) {
            return new Result(patch, List.of());
        }
        BlockDescriptor[] oldTable = patch.descriptorTable();
        HashMap<BlockDescriptor, Integer> newIndex = new HashMap<>();
        List<BlockDescriptor> newTable = new ArrayList<>();
        int[] remap = new int[oldTable.length];
        TreeSet<String> unimplemented = new TreeSet<>();
        for (int i = 0; i < oldTable.length; i++) {
            BlockDescriptor desc = oldTable[i];
            BlockState state = BlockStateResolver.resolve(desc);
            BlockState transformed = state;
            if (rotation != Rotation.NONE) {
                transformed = transformed.rotate(rotation);
            }
            if (mirror != Mirror.NONE) {
                transformed = transformed.mirror(mirror);
            }
            BlockDescriptor transformedDesc = BlockStateResolver.descriptorOf(transformed);
            Integer idx = newIndex.get(transformedDesc);
            if (idx == null) {
                idx = newTable.size();
                newIndex.put(transformedDesc, idx);
                newTable.add(transformedDesc);
            }
            remap[i] = idx;
            if (isModded(desc.name())
                    && !declaresOrientationOverride(state.getBlock().getClass())) {
                unimplemented.add(desc.name());
            }
        }
        List<SectionDelta> sections = new ArrayList<>();
        for (SectionDelta section : patch.sections()) {
            // Per-position refs: local index (KEEP=0) → palette entry →
            // remapped global ref; fromDescriptorRefs rebuilds the local
            // palette first-seen (§20.3 canonical form).
            int[] locals = section.states();
            int[] palette = section.localToDescriptor();
            int[] refs = new int[locals.length];
            for (int p = 0; p < locals.length; p++) {
                int local = locals[p];
                refs[p] = local == SectionDelta.KEEP ? -1 : remap[palette[local]];
            }
            sections.add(SectionDelta.fromDescriptorRefs(section.sectionX(),
                    section.sectionY(), section.sectionZ(), refs));
        }
        return new Result(Patch.of(newTable.toArray(new BlockDescriptor[0]), sections),
                List.copyOf(unimplemented));
    }

    /**
     * Core quarter turns → MC {@link Rotation}. Core k=1 maps
     * {@code (x,z)→(z,−x)} — right-handed about +Y, N→W — which is MC
     * COUNTERCLOCKWISE_90 ({@code getCounterClockWise}: N→W); k=3 maps
     * N→E, MC CLOCKWISE_90. The core patch API normalizes modulo 4, so the
     * switch guards with {@code & 3}.
     */
    static Rotation rotationOf(int quarterTurns) {
        switch (quarterTurns & 3) {
            case 1:
                return Rotation.COUNTERCLOCKWISE_90;
            case 2:
                return Rotation.CLOCKWISE_180;
            case 3:
                return Rotation.CLOCKWISE_90;
            default:
                return Rotation.NONE;
        }
    }

    /**
     * Core mirror axis → MC {@link Mirror}. LEFT_RIGHT flips the Z axis
     * (N↔S), FRONT_BACK flips the X axis (E↔W) — bytecode-verified via
     * {@code Mirror.getRotation}. Y has no MC counterpart: the position
     * transform repositions and the states pass through unchanged.
     */
    static Mirror mirrorOf(Patch.MirrorAxis axis) {
        if (axis == null) {
            return Mirror.NONE;
        }
        switch (axis) {
            case X:
                return Mirror.FRONT_BACK;
            case Z:
                return Mirror.LEFT_RIGHT;
            default:
                return Mirror.NONE; // Y — positions only (§21.6 conservative)
        }
    }

    /** True for a non-minecraft namespace (the modded-block reporting scope). */
    private static boolean isModded(String descriptorName) {
        int colon = descriptorName.indexOf(':');
        return colon > 0 && !"minecraft".equals(descriptorName.substring(0, colon));
    }

    /**
     * Whether the block class hierarchy (exclusive of
     * {@link BlockBehaviour}, whose identity defaults apply) declares a
     * {@code rotate} or {@code mirror} override. Declaration-only: a modded
     * class that declares neither keeps its captured orientation through
     * the transform and gets listed. A reflection anomaly is treated as
     * implemented — the warning is best-effort feedback (§22.7), never a
     * failure path.
     */
    private static boolean declaresOrientationOverride(Class<?> blockClass) {
        for (Class<?> c = blockClass; c != null && c != BlockBehaviour.class;
                c = c.getSuperclass()) {
            if (declares(c, "rotate", BlockState.class, Rotation.class)
                    || declares(c, "mirror", BlockState.class, Mirror.class)) {
                return true;
            }
        }
        return false;
    }

    private static boolean declares(Class<?> c, String name, Class<?>... params) {
        try {
            c.getDeclaredMethod(name, params);
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        } catch (RuntimeException e) {
            return true;
        }
    }
}
