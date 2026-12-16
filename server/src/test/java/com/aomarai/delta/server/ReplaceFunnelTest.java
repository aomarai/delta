package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.BlockPolicy;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.OldStateReader;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.ReplaceOperation;
import com.aomarai.delta.core.Selection;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * #150 acceptance funnel: the replace patch — what {@link ReplaceOperation}
 * actually builds — flows through the same plan-phase enforcement as every
 * other forward edit. {@code OpPipeline.validate()} itself is
 * config-bound (unit tests never read DeltaConfig — repo convention), so
 * these laws pin the two funnel inputs the E2E leg proves end-to-end:
 *
 * <ul>
 *   <li>the descriptor table the policy engine gates (M6-B, §33.9) — for
 *   replace this is {@code {to}} only: from-mask blocks are removed,
 *   never placed, so policy gates what lands, not what leaves;
 *   <li>the resolver's missing-mod input (#128): an unresolvable
 *   replacement stays the table's sole entry through construction and the
 *   wire round trip. The registry sweep itself (E_MISSING_BLOCKS) needs a
 *   bootstrapped BuiltInRegistries, which the no-bootstrap unit lane never
 *   has (BlueprintStoreTest's documented convention) — the end-to-end
 *   missing-mod rejection leg (E2E phase 35, the {@code missing} proof
 *   piece) proves the sweep against a live world.
 * </ul>
 */
class ReplaceFunnelTest {

    private static final BlockDescriptor STONE = BlockDescriptor.of("minecraft:stone");
    private static final BlockDescriptor DIRT = BlockDescriptor.of("minecraft:dirt");

    private static final BlockPolicy.TagLookup NO_TAGS = (tagKey, blockId) -> false;

    /** Uniform-stone old world: every position matches the plain-stone mask. */
    private static final class StoneWorld implements OldStateReader {

        @Override
        public void readSection(long sx, long sy, long sz, BlockDescriptor[] out) {
            Arrays.fill(out, STONE);
        }
    }

    private static BlockPolicyEngine.Ruleset ruleset(List<String> denyIds,
            List<String> denyTags, List<String> denyNamespaces,
            List<String> allowIds, List<String> overrides) {
        return BlockPolicyEngine.rulesFrom(
                new BlockPolicyEngine.PolicyLists(denyIds, denyTags, denyNamespaces,
                        allowIds, List.of(), List.of(), overrides),
                List.of());
    }

    @Test
    void replaceTableIsToOnlyAndPolicyGated() {
        Patch patch = new ReplaceOperation(STONE, DIRT,
                Selection.box(0, 0, 0, 15, 15, 15), 1L).toPatch(new StoneWorld());
        // The table is {to} only — the from-mask (stone) is removed, never
        // placed: §33.9 policy governs what lands, not what leaves.
        assertEquals(1, patch.descriptorTable().length);
        assertEquals("minecraft:dirt", patch.descriptorTable()[0].name());
        // A deny rule on the replacement rejects the whole op — the same
        // engine gate every forward edit inherits (M6-B).
        BlockPolicyEngine.Ruleset rules = ruleset(List.of("minecraft:dirt"),
                List.of(), List.of(), List.of(), List.of());
        DeltaException thrown = assertThrows(DeltaException.class,
                () -> BlockPolicyEngine.checkTable(patch.descriptorTable(),
                        PolicySubject.CONSOLE, rules, NO_TAGS));
        assertEquals(ErrorCode.E_UNSUPPORTED_BLOCK, thrown.code());
        assertTrue(thrown.getMessage().contains("minecraft:dirt"));
        // A rule on the REMOVED mask does not reject: removal is not
        // placement — the mask never enters the table.
        BlockPolicyEngine.Ruleset maskRules = ruleset(List.of("minecraft:stone"),
                List.of(), List.of(), List.of(), List.of());
        assertDoesNotThrow(() -> BlockPolicyEngine.checkTable(patch.descriptorTable(),
                PolicySubject.CONSOLE, maskRules, NO_TAGS));
    }

    @Test
    void unresolvableReplacementStaysAsSoleTableEntry() {
        // The funnel's input half: an unresolvable `to` survives op
        // construction and the wire round trip as the table's SOLE entry —
        // exactly the descriptor the pipeline's resolver sweep consumes
        // (#128: fail-fast, never a partial swap). The sweep itself needs
        // the bootstrapped registry the unit lane never has; the E2E
        // missing-mod leg proves it end-to-end (phase 35).
        BlockDescriptor ghost = BlockDescriptor.of("mymod:definitely_missing_block");
        Patch patch = new ReplaceOperation(STONE, ghost,
                Selection.box(0, 0, 0, 3, 3, 3), 1L).toPatch(new StoneWorld());
        assertEquals(1, patch.descriptorTable().length);
        assertEquals(ghost, patch.descriptorTable()[0]);
        Patch parsed = Patch.parse(patch.serialize());
        assertEquals(ghost, parsed.descriptorTable()[0],
                "the unresolvable name survives the wire round trip");
    }
}
