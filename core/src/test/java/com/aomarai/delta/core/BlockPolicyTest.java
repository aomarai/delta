package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Pure block-policy model tests (#125 acceptance): entry grammar,
 * precedence (id &gt; tag &gt; namespace, fail-closed ties), permission-group
 * scoping (§33.9), the conservative default deny seeds (§33.3) and the
 * classification vocabulary (§23.2). The registry-backed wiring is
 * server-side ({@code BlockPolicyEngine}) and covered there with fakes.
 */
class BlockPolicyTest {

    /** Fake tag membership: one known tag, everything else absent. */
    private static final BlockPolicy.TagLookup TAGS = (tagKey, blockId) ->
            "delta:tags/forbidden".equals(tagKey) && "delta:cursed_block".equals(blockId);

    private static final java.util.function.Predicate<String> NO_GROUPS = group -> false;

    private static BlockPolicy.Rule rule(String entry, BlockPolicy.Action action) {
        Optional<BlockPolicy.Rule> parsed = BlockPolicy.parseEnforcementEntry(entry, action);
        assertTrue(parsed.isPresent(), "entry should parse: " + entry);
        return parsed.get();
    }

    @Test
    void parsesIdTagNamespaceAndScopeForms() {
        BlockPolicy.Rule id = rule("minecraft:stone", BlockPolicy.Action.DENY);
        assertInstanceOf(BlockPolicy.IdSelector.class, id.selector());
        assertEquals(0, id.selector().specificity());
        assertTrue(id.scopeGroup().isEmpty());

        BlockPolicy.Rule tag = rule("#delta:tags/forbidden", BlockPolicy.Action.DENY);
        assertInstanceOf(BlockPolicy.TagSelector.class, tag.selector());
        assertEquals(1, tag.selector().specificity());

        BlockPolicy.Rule ns = rule("delta:", BlockPolicy.Action.DENY);
        assertInstanceOf(BlockPolicy.NamespaceSelector.class, ns.selector());
        assertEquals(2, ns.selector().specificity());

        BlockPolicy.Rule scoped = rule("@delta.admin:minecraft:stone", BlockPolicy.Action.ALLOW);
        assertEquals(Optional.of("delta.admin"), scoped.scopeGroup());
        assertEquals(BlockPolicy.Action.ALLOW, scoped.action());
    }

    @Test
    void malformedEntriesParseEmpty() {
        assertTrue(BlockPolicy.parseEnforcementEntry("", BlockPolicy.Action.DENY).isEmpty());
        assertTrue(BlockPolicy.parseEnforcementEntry("bareword", BlockPolicy.Action.DENY).isEmpty());
        assertTrue(BlockPolicy.parseEnforcementEntry("#tag_without_ns", BlockPolicy.Action.DENY)
                .isEmpty());
        // Empty group name / bare "@word": malformed, never a rule.
        assertTrue(BlockPolicy.parseEnforcementEntry("@:delta:x", BlockPolicy.Action.DENY)
                .isEmpty());
        assertTrue(BlockPolicy.parseEnforcementEntry("@delta.admin", BlockPolicy.Action.DENY)
                .isEmpty());
    }

    @Test
    void defaultSeedsDenyCommandStyleAndTechnicalBlocks() {
        List<BlockPolicy.Rule> rules = BlockPolicy.DEFAULT_DENY_IDS.stream()
                .map(entry -> rule(entry, BlockPolicy.Action.DENY))
                .toList();
        assertFalse(BlockPolicy.decide("minecraft:command_block", rules, TAGS, NO_GROUPS)
                .allowed());
        assertFalse(BlockPolicy.decide("minecraft:cave_air", rules, TAGS, NO_GROUPS).allowed());
        assertTrue(BlockPolicy.decide("minecraft:gold_block", rules, TAGS, NO_GROUPS).allowed());
        // §33.3 seeds classify technical.
        assertEquals(BlockClass.TECHNICAL, BlockPolicy.defaultClassify("minecraft:jigsaw"));
        assertEquals(BlockClass.SAFE, BlockPolicy.defaultClassify("minecraft:stone"));
    }

    @Test
    void specificityBeatsActionAndTiesFailClosed() {
        BlockPolicy.Rule nsDeny = rule("delta:", BlockPolicy.Action.DENY);
        BlockPolicy.Rule idAllow = rule("delta:relic", BlockPolicy.Action.ALLOW);
        // id (0) beats namespace (2): the specific allow wins.
        assertTrue(BlockPolicy.decide("delta:relic", List.of(nsDeny, idAllow), TAGS, NO_GROUPS)
                .allowed());
        // Other ids of the namespace stay denied.
        assertFalse(BlockPolicy.decide("delta:other", List.of(nsDeny, idAllow), TAGS, NO_GROUPS)
                .allowed());

        BlockPolicy.Rule idDeny = rule("delta:relic", BlockPolicy.Action.DENY);
        // Same specificity, allow listed first: DENY wins (fail-closed).
        BlockPolicy.Decision decision =
                BlockPolicy.decide("delta:relic", List.of(idAllow, idDeny), TAGS, NO_GROUPS);
        assertFalse(decision.allowed());
        BlockPolicy.Decision.Denied denied = assertInstanceOf(BlockPolicy.Decision.Denied.class,
                decision);
        assertEquals("delta:relic", denied.blockId());
        assertEquals("id delta:relic", denied.rule().selector().describe());
    }

    @Test
    void tagRulesMatchThroughTheLookup() {
        BlockPolicy.Rule tagDeny = rule("#delta:tags/forbidden", BlockPolicy.Action.DENY);
        assertFalse(BlockPolicy.decide("delta:cursed_block", List.of(tagDeny), TAGS, NO_GROUPS)
                .allowed());
        assertTrue(BlockPolicy.decide("delta:normal_block", List.of(tagDeny), TAGS, NO_GROUPS)
                .allowed());
    }

    @Test
    void scopedRulesApplyOnlyToGroupHolders() {
        BlockPolicy.Rule scopedDeny = rule("@delta.admin:delta:relic", BlockPolicy.Action.DENY);
        java.util.function.Predicate<String> isAdmin = "delta.admin"::equals;
        // Console-shaped actor (no groups): the scoped rule never applies.
        assertTrue(BlockPolicy.decide("delta:relic", List.of(scopedDeny), TAGS, NO_GROUPS)
                .allowed());
        // Group holder: it binds.
        assertFalse(
                BlockPolicy.decide("delta:relic", List.of(scopedDeny), TAGS, isAdmin).allowed());
        // Unscoped rules bind everyone regardless.
        BlockPolicy.Rule always = rule("delta:relic", BlockPolicy.Action.DENY);
        assertFalse(BlockPolicy.decide("delta:relic", List.of(always), TAGS, NO_GROUPS).allowed());
    }

    @Test
    void scopedAllowIsTheExceptionChannelOverGeneralDenies() {
        BlockPolicy.Rule generalDeny = rule("minecraft:command_block", BlockPolicy.Action.DENY);
        BlockPolicy.Rule adminAllow =
                rule("@delta.admin:minecraft:command_block", BlockPolicy.Action.ALLOW);
        List<BlockPolicy.Rule> rules = List.of(generalDeny, adminAllow);
        java.util.function.Predicate<String> isAdmin = "delta.admin"::equals;
        // Console-shaped actor (no groups): the scoped allow never applies.
        assertFalse(
                BlockPolicy.decide("minecraft:command_block", rules, TAGS, NO_GROUPS).allowed());
        // Group member: the scoped rule outranks the general deny (§33.9).
        assertTrue(
                BlockPolicy.decide("minecraft:command_block", rules, TAGS, isAdmin).allowed());
        // Full-equality ties still fail closed: two unscoped rules, deny wins.
        assertFalse(BlockPolicy.decide("minecraft:command_block",
                List.of(rule("minecraft:command_block", BlockPolicy.Action.ALLOW), generalDeny),
                TAGS, NO_GROUPS).allowed());
    }

    @Test
    void classificationOverridesNeverAffectEnforcement() {
        Optional<BlockPolicy.Rule> override =
                BlockPolicy.parseClassificationEntry("delta:relic=unsafe");
        assertTrue(override.isPresent());
        assertEquals(BlockClass.UNSAFE, override.get().classification().orElseThrow());
        assertEquals(Optional.empty(), override.get().scopeGroup());
        // A CLASSIFY rule in the list does not deny anything.
        assertTrue(BlockPolicy.decide("delta:relic", List.of(override.get()), TAGS, NO_GROUPS)
                .allowed());
        // Malformed overrides parse empty (§26.1 warn-and-skip).
        assertTrue(BlockPolicy.parseClassificationEntry("delta:relic").isEmpty());
        assertTrue(BlockPolicy.parseClassificationEntry("delta:relic=notaclasses").isEmpty());
    }

    @Test
    void classifyResolvesOverridesThenConservativeDefaults() {
        BlockPolicy.Rule override =
                BlockPolicy.parseClassificationEntry("delta:relic=conditionally_safe")
                        .orElseThrow();
        List<BlockPolicy.Rule> rules = List.of(override);
        assertEquals(BlockClass.CONDITIONALLY_SAFE,
                BlockPolicy.classify("delta:relic", rules, TAGS, NO_GROUPS));
        // No override: the §33.3 default layer answers.
        assertEquals(BlockClass.TECHNICAL,
                BlockPolicy.classify("minecraft:command_block", rules, TAGS, NO_GROUPS));
        assertEquals(BlockClass.SAFE,
                BlockPolicy.classify("minecraft:stone", rules, TAGS, NO_GROUPS));
    }

    @Test
    void modeEntriesParseIdTagNamespaceAndScopedForms() {
        // <selector>=MODE:<name> — the mode grammar (#126): the prefix is
        // case-insensitive and the mode name parses case-insensitively too.
        Optional<BlockPolicy.Rule> id =
                BlockPolicy.parseClassificationEntry("delta:relic=MODE:smart");
        assertTrue(id.isPresent());
        assertInstanceOf(BlockPolicy.IdSelector.class, id.get().selector());
        assertEquals(Optional.of(PlacementMode.SMART), id.get().mode());
        assertTrue(id.get().classification().isEmpty());

        Optional<BlockPolicy.Rule> upper =
                BlockPolicy.parseClassificationEntry("delta:relic=mode:STRICT_EVENTS");
        assertTrue(upper.isPresent());
        assertEquals(Optional.of(PlacementMode.STRICT_EVENTS), upper.get().mode());

        Optional<BlockPolicy.Rule> tag = BlockPolicy.parseClassificationEntry(
                "#delta:tags/forbidden=MODE:raw");
        assertTrue(tag.isPresent());
        assertInstanceOf(BlockPolicy.TagSelector.class, tag.get().selector());
        assertEquals(Optional.of(PlacementMode.RAW), tag.get().mode());

        Optional<BlockPolicy.Rule> ns =
                BlockPolicy.parseClassificationEntry("delta:=MODE:smart");
        assertTrue(ns.isPresent());
        assertInstanceOf(BlockPolicy.NamespaceSelector.class, ns.get().selector());
        assertEquals(Optional.of(PlacementMode.SMART), ns.get().mode());

        Optional<BlockPolicy.Rule> scoped = BlockPolicy.parseClassificationEntry(
                "@delta.admin:delta:relic=MODE:smart");
        assertTrue(scoped.isPresent());
        assertEquals(Optional.of("delta.admin"), scoped.get().scopeGroup());
        assertEquals(Optional.of(PlacementMode.SMART), scoped.get().mode());
    }

    @Test
    void malformedModeEntriesParseEmpty() {
        // Unknown or empty mode name: malformed (§26.1 warn-and-skip),
        // never a rule.
        assertTrue(BlockPolicy.parseClassificationEntry("delta:relic=MODE:").isEmpty());
        assertTrue(BlockPolicy.parseClassificationEntry("delta:relic=MODE:notamode").isEmpty());
        // A bare selector without "=" is never a classify/mode entry.
        assertTrue(BlockPolicy.parseClassificationEntry("delta:relic").isEmpty());
    }

    @Test
    void resolveModeFollowsSpecificityAndScoping() {
        BlockPolicy.Rule idMode =
                BlockPolicy.parseClassificationEntry("delta:relic=MODE:smart").orElseThrow();
        BlockPolicy.Rule nsMode =
                BlockPolicy.parseClassificationEntry("delta:=MODE:strict_events").orElseThrow();
        List<BlockPolicy.Rule> rules = List.of(nsMode, idMode);
        // id (0) beats namespace (2); no match is empty — the caller
        // falls back to the global default.
        assertEquals(Optional.of(PlacementMode.SMART),
                BlockPolicy.resolveMode("delta:relic", rules, TAGS, NO_GROUPS));
        assertEquals(Optional.of(PlacementMode.STRICT_EVENTS),
                BlockPolicy.resolveMode("delta:other", rules, TAGS, NO_GROUPS));
        assertEquals(Optional.empty(),
                BlockPolicy.resolveMode("minecraft:stone", rules, TAGS, NO_GROUPS));
        // Scoped beats unscoped at equal specificity.
        BlockPolicy.Rule scoped =
                BlockPolicy.parseClassificationEntry("@delta.admin:delta:relic=MODE:raw")
                        .orElseThrow();
        java.util.function.Predicate<String> isAdmin = "delta.admin"::equals;
        assertEquals(Optional.of(PlacementMode.RAW),
                BlockPolicy.resolveMode("delta:relic", List.of(idMode, scoped), TAGS, isAdmin));
        assertEquals(Optional.of(PlacementMode.SMART),
                BlockPolicy.resolveMode("delta:relic", List.of(idMode, scoped), TAGS, NO_GROUPS));
        // Full-equality ties keep config order: the first listed wins.
        BlockPolicy.Rule later =
                BlockPolicy.parseClassificationEntry("delta:relic=MODE:raw").orElseThrow();
        assertEquals(Optional.of(PlacementMode.SMART),
                BlockPolicy.resolveMode("delta:relic", List.of(idMode, later), TAGS, NO_GROUPS));
    }

    @Test
    void modeRulesNeverClassifyOrEnforce() {
        BlockPolicy.Rule modeRule =
                BlockPolicy.parseClassificationEntry("delta:relic=MODE:smart").orElseThrow();
        List<BlockPolicy.Rule> rules = List.of(modeRule);
        // classify() skips mode-only rules: the conservative default answers.
        assertEquals(BlockClass.SAFE,
                BlockPolicy.classify("delta:relic", rules, TAGS, NO_GROUPS));
        // decide() never sees CLASSIFY rules: the mode rule denies nothing.
        assertTrue(BlockPolicy.decide("delta:relic", rules, TAGS, NO_GROUPS).allowed());
    }
}
