package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.BlockPolicy;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Policy engine tests (#125 acceptance): ruleset building from config
 * strings, the validation seam ({@code checkTable}) every channel
 * funnels through, and the funnel double proving a future entry point
 * (clipboard-import shape) inherits enforcement without re-plumbing.
 * Headless by construction: the injected-ruleset and injected-lookup
 * seams keep config loading and the registry out of unit tests (the
 * config wiring itself is proven end-to-end by the E2E denial leg).
 */
class BlockPolicyEngineTest {

    private static final BlockPolicy.TagLookup NO_TAGS = (tagKey, blockId) -> false;

    /** Fake tag membership: one known tag, everything else absent. */
    private static final BlockPolicy.TagLookup CURSED_TAG = (tagKey, blockId) ->
            "delta:tags/forbidden".equals(tagKey) && "delta:cursed_block".equals(blockId);

    private static BlockPolicyEngine.Ruleset ruleset(List<String> denyIds, List<String> denyTags,
            List<String> denyNamespaces, List<String> allowIds, List<String> overrides) {
        return BlockPolicyEngine.rulesFrom(
                new BlockPolicyEngine.PolicyLists(denyIds, denyTags, denyNamespaces, allowIds,
                        List.of(), List.of(), overrides),
                List.of());
    }

    private static PolicySubject actorWithGroup(String group) {
        return new PolicySubject("test-uuid", "Tester", group::equals);
    }

    @Test
    void defaultSeedsDenyCommandStyleBlocksThroughTheSeam() {
        BlockPolicyEngine.Ruleset rules = ruleset(BlockPolicy.DEFAULT_DENY_IDS, List.of(),
                List.of(), List.of(), List.of());
        assertEquals(0, rules.malformed());
        BlockDescriptor[] table = {
                BlockDescriptor.of("minecraft:command_block"),
                BlockDescriptor.of("minecraft:gold_block"),
        };
        DeltaException thrown = assertThrows(DeltaException.class,
                () -> BlockPolicyEngine.checkTable(table, PolicySubject.CONSOLE, rules, NO_TAGS));
        assertEquals(ErrorCode.E_UNSUPPORTED_BLOCK, thrown.code());
        // §22.6: the rejection lists affected block types + the rule that fired.
        assertTrue(thrown.getMessage().contains("minecraft:command_block"));
        assertTrue(thrown.getMessage().contains("id minecraft:command_block"));
        assertFalse(thrown.getMessage().contains("gold_block"));
    }

    @Test
    void funnelDoubleClipboardShapeInheritsEnforcement() {
        // Acceptance (#125): a future entry point (clipboard import /
        // macro, M7) routes through the pipeline and inherits the SAME
        // validation seam — driving it directly with a fabricated
        // multi-block table proves coverage without re-plumbing.
        BlockPolicyEngine.Ruleset rules = ruleset(List.of(), List.of("#delta:tags/forbidden"),
                List.of("somemod:"), List.of(), List.of());
        BlockDescriptor[] clipboardShaped = {
                BlockDescriptor.of("delta:cursed_block"),
                BlockDescriptor.of("somemod:gear"),
                BlockDescriptor.of("minecraft:stone"),
        };
        DeltaException thrown = assertThrows(DeltaException.class,
                () -> BlockPolicyEngine.checkTable(clipboardShaped, PolicySubject.CONSOLE,
                        rules, CURSED_TAG));
        assertEquals(ErrorCode.E_UNSUPPORTED_BLOCK, thrown.code());
        assertTrue(thrown.getMessage().contains("delta:cursed_block"));
        assertTrue(thrown.getMessage().contains("somemod:gear"));
        assertTrue(thrown.getMessage().contains("tag delta:tags/forbidden"));
        assertTrue(thrown.getMessage().contains("namespace somemod"));
        // The clean id is never named in the rejection.
        assertFalse(thrown.getMessage().contains("minecraft:stone"));
    }

    @Test
    void scopedAllowExceptionsBindOnlyGroupHolders() {
        BlockPolicyEngine.Ruleset rules = ruleset(
                List.of("minecraft:command_block"), List.of(), List.of(),
                List.of("@delta.admin:minecraft:command_block"), List.of());
        BlockDescriptor[] table = { BlockDescriptor.of("minecraft:command_block") };
        // Console-shaped actor: no groups — the deny stands (§33.9).
        assertThrows(DeltaException.class, () -> BlockPolicyEngine.checkTable(table,
                PolicySubject.CONSOLE, rules, NO_TAGS));
        // Group holder: the scoped allow outranks the general deny.
        assertDoesNotThrow(() -> BlockPolicyEngine.checkTable(table,
                actorWithGroup("delta.admin"), rules, NO_TAGS));
        // A different group: the scoped rule does not apply — deny stands.
        assertThrows(DeltaException.class, () -> BlockPolicyEngine.checkTable(table,
                actorWithGroup("other.group"), rules, NO_TAGS));
    }

    @Test
    void malformedEntriesAreCountedAndSkipped() {
        BlockPolicyEngine.Ruleset rules = ruleset(
                List.of("minecraft:command_block", "garbage", "", "#tag_without_ns"),
                List.of(), List.of(), List.of(),
                List.of("delta:relic=notaclass", "delta:good=unsafe"));
        // malformed: "garbage" (bareword), "" (empty), "#tag_without_ns"
        // (tag without a namespace) and "delta:relic=notaclass" (unknown
        // class) — the well-formed entries must still enforce.
        assertEquals(4, rules.malformed());
        // The well-formed entries still enforce.
        BlockDescriptor[] table = { BlockDescriptor.of("minecraft:command_block") };
        assertThrows(DeltaException.class, () -> BlockPolicyEngine.checkTable(table,
                PolicySubject.CONSOLE, rules, NO_TAGS));
    }

    @Test
    void classificationOverridesNeverDeny() {
        BlockPolicyEngine.Ruleset rules = ruleset(List.of(), List.of(), List.of(), List.of(),
                List.of("delta:relic=unsafe"));
        BlockDescriptor[] table = { BlockDescriptor.of("delta:relic") };
        assertDoesNotThrow(
                () -> BlockPolicyEngine.checkTable(table, PolicySubject.CONSOLE, rules, NO_TAGS));
    }

    @Test
    void unsafeBlockStanceRejectsWithTypedMessage() {
        // Block stance (§33.8 "blocked by default"): exactly the
        // rejection field is set — typed §22.6 text naming the affected
        // type, no warning argument.
        BlockPolicyEngine.Ruleset rules = ruleset(List.of(), List.of(), List.of(), List.of(),
                List.of("delta:relic=unsafe"));
        BlockDescriptor[] table = {
                BlockDescriptor.of("delta:relic"),
                BlockDescriptor.of("minecraft:stone"),
        };
        BlockPolicyEngine.UnsafeCheck check =
                BlockPolicyEngine.checkUnsafe(table, rules, NO_TAGS, true);
        assertNotNull(check.rejectMessage());
        assertNull(check.warningArgument());
        assertTrue(check.rejectMessage().contains("delta:relic"));
        assertFalse(check.rejectMessage().contains("minecraft:stone"));
    }

    @Test
    void unsafeRawStanceWarnsWithCappedIdList() {
        // Raw stance: no rejection; the visible §22.7 warning argument is
        // the capped id list (§26.1 bounded text: MAX_LISTED + "+N more").
        List<String> overrides = new ArrayList<>();
        List<BlockDescriptor> descriptors = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            String id = "delta:unsafe_" + i;
            overrides.add(id + "=unsafe");
            descriptors.add(BlockDescriptor.of(id));
        }
        BlockPolicyEngine.Ruleset rules =
                ruleset(List.of(), List.of(), List.of(), List.of(), overrides);
        BlockPolicyEngine.UnsafeCheck check = BlockPolicyEngine.checkUnsafe(
                descriptors.toArray(BlockDescriptor[]::new), rules, NO_TAGS, false);
        assertNull(check.rejectMessage());
        assertNotNull(check.warningArgument());
        assertTrue(check.warningArgument().contains("delta:unsafe_7"));
        assertFalse(check.warningArgument().contains("delta:unsafe_8"));
        assertTrue(check.warningArgument().contains("+2 more"));
    }

    @Test
    void cleanTableYieldsNoUnsafeCheck() {
        // No unsafe ids: both fields null in both stances — the caller
        // places without rejection and without warning.
        BlockPolicyEngine.Ruleset rules = ruleset(List.of(), List.of(), List.of(), List.of(),
                List.of("delta:relic=unsafe"));
        BlockDescriptor[] table = {
                BlockDescriptor.of("minecraft:stone"),
                BlockDescriptor.of("delta:other"),
        };
        BlockPolicyEngine.UnsafeCheck blockStance =
                BlockPolicyEngine.checkUnsafe(table, rules, NO_TAGS, true);
        BlockPolicyEngine.UnsafeCheck rawStance =
                BlockPolicyEngine.checkUnsafe(table, rules, NO_TAGS, false);
        assertNull(blockStance.rejectMessage());
        assertNull(blockStance.warningArgument());
        assertNull(rawStance.rejectMessage());
        assertNull(rawStance.warningArgument());
    }

    @Test
    void duplicateUnsafeIdsAreListedOnce() {
        // checkUnsafe dedupes: a multi-cell fill of one unsafe block names
        // the TYPE once (§22.6 "block type(s)" — the id list is types,
        // never cells).
        BlockPolicyEngine.Ruleset rules = ruleset(List.of(), List.of(), List.of(), List.of(),
                List.of("delta:relic=unsafe"));
        BlockDescriptor[] table = {
                BlockDescriptor.of("delta:relic"),
                BlockDescriptor.of("delta:relic"),
                BlockDescriptor.of("delta:relic"),
        };
        BlockPolicyEngine.UnsafeCheck check =
                BlockPolicyEngine.checkUnsafe(table, rules, NO_TAGS, true);
        assertTrue(check.rejectMessage().contains("for 1 block type(s)"));
    }
}
