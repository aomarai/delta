package com.aomarai.delta.server;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.core.SectionDelta;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Reads a selection out of the world into a {@link Patch} (#135, §19.5
 * "copy: read a region into the clipboard") — the capture side of the edit
 * loop. The output is a normal forward patch (§20.3 canonical sections), so
 * everything downstream — store accounting, paste, the pipeline's policy
 * gates — treats a clipboard like any other patch.
 *
 * <p>Semantics, documented per §19.8 and §21.6:
 * <ul>
 *   <li><b>Unloaded chunks refuse, they do not wait.</b> A section whose
 *       chunk is absent fails the whole capture with the typed
 *       {@code E_UNLOADED}: §19.8's "load within a limit, then refuse" —
 *       progressive loading is a job concern (§21.4), a synchronous
 *       command capture is not, and reading absent chunks would copy
 *       vacuous air instead of the region.</li>
 *   <li><b>The mask is strict descriptor equality</b> (§21.6 P0 mask
 *       parameter): a position is captured only when its descriptor equals
 *       the mask (state + properties). Tag or property-pattern matching is
 *       not in P0.</li>
 *   <li><b>Air is skipped unless included.</b> "Air" is exactly
 *       {@code minecraft:air}: cave_air and void_air are distinct block
 *       types with their own descriptors — they capture (and paste back
 *       through the policy gate, denied by default) like any other block.</li>
 *   <li><b>First-seen descriptor table</b> in visit order (§21.1's stable
 *       iteration), used-only palettes per section (§20.3 canonical form),
 *       all-KEEP sections dropped — {@link Patch}'s construction rules then
 *       produce a canonical patch directly.</li>
 * </ul>
 *
 * <p>Per-position work follows the job path's budget (§21.1): one
 * {@code getBlockState} through a reused {@link MutableBlockPos} (the
 * {@code UndoConflictCheck} read-loop pattern) and one descriptor identity
 * lookup through a per-invocation cache keyed by canonical state —
 * {@link BlockStateResolver#descriptorOf} runs once per distinct state.
 * {@code referencedMods} collects the distinct non-minecraft namespaces
 * (§20.7 "mods referenced"); their loader versions ride along (#137).
 * Block-entity cells snapshot their full metadata while still in place
 * (§4.5's capture-before-removal order).
 */
final class ClipboardCapture {

    /**
     * A finished capture: the patch plus its metadata (§20.7 minus the
     * persistence fields the command stamps: dimension, timestamp, author,
     * data version). {@code blockEntities} carries the §4.5 blobs (full
     * metadata, world positions) of every captured cell that had one —
     * cut stores them BEFORE the removal replaces the blocks; a cell
     * whose entity the level could not produce contributes no blob (§33.11
     * lenient). {@code referencedModVersions} is the loader-resolved list
     * parallel to {@code referencedMods} (#137).
     */
    record Capture(Patch patch, int originX, int originY, int originZ,
            List<String> referencedMods, Map<BlockPos, CompoundTag> blockEntities,
            List<String> referencedModVersions, long cellCount) {}

    /** The canonical {@code minecraft:air} descriptor — the air-skip test and cut's removal fill (§19.5). */
    static final BlockDescriptor AIR =
            BlockStateResolver.descriptorOf(Blocks.AIR.defaultBlockState());

    private ClipboardCapture() {}

    /**
     * Captures the selection into a patch.
     *
     * @param mask strict descriptor equality filter, or null for every block
     * @param includeAir capture {@code minecraft:air} positions too (they
     *     matter when the copy is later pasted over a mixed region)
     * @throws DeltaException {@code E_UNLOADED} when a section's chunk is
     *     absent (§19.8), or whatever the descriptor resolver throws for a
     *     state the registry can no longer name (typed codes only, §22.6)
     */
    static Capture capture(Level level, Selection selection, BlockDescriptor mask,
            boolean includeAir) {
        HashMap<BlockState, BlockDescriptor> stateCache = new HashMap<>();
        HashMap<BlockDescriptor, Integer> table = new HashMap<>();
        List<BlockDescriptor> descriptors = new ArrayList<>();
        List<SectionDelta> sections = new ArrayList<>();
        HashMap<BlockPos, CompoundTag> blobs = new HashMap<>();
        long[] cellCount = new long[1];
        MutableBlockPos pos = new MutableBlockPos();
        // forEachSection visits in the (y, z, x) order Patch's construction
        // requires; a box selection never classifies OUTSIDE, and the guard
        // keeps the capture correct for any future shape.
        selection.forEachSection((sx, sy, sz, cls) -> {
            if (cls == Selection.SectionClass.OUTSIDE) {
                return;
            }
            // §19.8: refuse rather than read vacuous air. Section x,z are
            // chunk x,z (16 blocks per column); the int cast is bounded by
            // the §20.1 coordinate-space caps — the same guard FillOperation's
            // section build and UndoConflictCheck rely on.
            if (level.getChunkSource().getChunkNow((int) sx, (int) sz) == null) {
                throw new DeltaException(ErrorCode.E_UNLOADED,
                        "section [" + sx + ", " + sy + ", " + sz
                                + "] is not loaded; copy refuses instead of reading vacuous air");
            }
            // 0 is a valid descriptor ref; unvisited positions must be -1
            // (the FillOperation section-build pattern).
            int[] refs = new int[SectionDelta.SECTION_VOLUME];
            Arrays.fill(refs, -1);
            long baseX = sx << 4;
            long baseY = sy << 4;
            long baseZ = sz << 4;
            selection.forEachPositionInSection(sx, sy, sz, (x, y, z) -> {
                BlockState state = level.getBlockState(pos.set(x, y, z));
                BlockDescriptor desc = stateCache.get(state);
                if (desc == null) {
                    desc = BlockStateResolver.descriptorOf(state);
                    stateCache.put(state, desc);
                }
                if (!includeAir && desc.equals(AIR)) {
                    return;
                }
                if (mask != null && !desc.equals(mask)) {
                    return;
                }
                Integer index = table.get(desc);
                if (index == null) {
                    index = descriptors.size();
                    table.put(desc, index);
                    descriptors.add(desc);
                }
                // Local layout: (ly << 8) | (lz << 4) | lx (§21.1).
                refs[(int) (((y - baseY) << 8) | ((z - baseZ) << 4) | (x - baseX))] = index;
                // §4.5 capture order: the blob is snapshotted WHILE the
                // block is still in place (cut stores before the removal
                // replaces it). A level that cannot produce the entity
                // contributes no blob — §33.11 lenient, the state still
                // captures.
                if (state.hasBlockEntity()) {
                    BlockEntity entity = level.getBlockEntity(pos);
                    if (entity != null) {
                        blobs.put(new BlockPos((int) x, (int) y, (int) z),
                                entity.saveWithFullMetadata(level.registryAccess()));
                    }
                }
                cellCount[0]++;
            });
            boolean any = false;
            for (int ref : refs) {
                if (ref != -1) {
                    any = true;
                    break;
                }
            }
            if (any) {
                sections.add(SectionDelta.fromDescriptorRefs((int) sx, (int) sy, (int) sz, refs));
            }
        });
        // §20.7 referenced mods + origin: the derivation is shared with the
        // #136 upload path (ClipboardArtifact.referencedModsOf — kept there
        // because this class holds an eagerly-initialized MC constant).
        BlockDescriptor[] descriptorTable = descriptors.toArray(new BlockDescriptor[0]);
        List<String> referencedMods = ClipboardArtifact.referencedModsOf(descriptorTable);
        // Origin = the selection's minimum corner (§20.7 "origin"). The int
        // cast is bounded by the §20.1 coordinate-space invariant, same as
        // every section coordinate above.
        return new Capture(
                Patch.of(descriptorTable, sections),
                (int) selection.minX(), (int) selection.minY(), (int) selection.minZ(),
                referencedMods, Map.copyOf(blobs),
                ClipboardMetadata.resolveVersions(referencedMods), cellCount[0]);
    }

}
