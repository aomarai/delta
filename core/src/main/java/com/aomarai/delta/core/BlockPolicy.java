package com.aomarai.delta.core;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * The pure block-policy model (§33.9, §23.2): allow/deny rules by
 * block id, tag or mod namespace — optionally scoped to a permission
 * group — plus the classification vocabulary ({@link BlockClass}).
 * No Minecraft types: the server wires the live registry and the
 * config lists into this model (server's {@code BlockPolicyEngine});
 * enforcement is server-side and the client's view of the rules is
 * advisory (§33.9, §33.10).
 *
 * <p>Entry syntax (§26.1 config lists, parsed here so the grammar has
 * one source):
 * <ul>
 *   <li>{@code minecraft:stone} — exact block id</li>
 *   <li>{@code #mymod:tags/ore} — block tag (identifier form)</li>
 *   <li>{@code delta:} — every block of a mod namespace (trailing colon)</li>
 *   <li>{@code @delta.admin:minecraft:stone} — the rule is scoped to
 *       permission group {@code delta.admin} (§33.9 "rules can be
 *       scoped by permission group"): it applies only to actors holding
 *       that group. The console holds no groups (§19.5), so scoped
 *       rules never apply to it; unscoped rules bind it like everyone.</li>
 *   <li>classification overrides (§23.2): {@code <selector>=<CLASS>},
 *       e.g. {@code delta:relic=unsafe}</li>
 *   <li>placement-mode overrides (#126, §33.8): {@code <selector>=MODE:<name>},
 *       e.g. {@code minecraft:oak_fence=MODE:smart} — name is
 *       {@code raw | smart | strict_events} ({@link PlacementMode})</li>
 * </ul>
 *
 * <p>Precedence is deterministic: exact id beats tag beats namespace;
 * a group-scoped rule beats its unscoped twin at the same level
 * (§33.9 scoping is the exception channel — e.g. an admin-only allow
 * over a general deny); ties at full equality (same level AND same
 * scope) are DENY — fail-closed; among fully equal rules the config
 * order decides (first wins). Classification rules never affect
 * enforcement — they resolve a {@link BlockClass} (or, with {@code MODE:},
 * a {@link PlacementMode} — #126) for consumers (#126 placement modes,
 * §33.3 UI toggles).
 */
public final class BlockPolicy {

    /** Rule outcome: placement enforcement, or classification metadata. */
    public enum Action {
        DENY, ALLOW, CLASSIFY
    }

    /**
     * One policy rule: selector × outcome, optionally group-scoped.
     * {@code classification} is present exactly for {@link
     * Action#CLASSIFY} rules that resolve a {@link BlockClass};
     * {@code mode} is present exactly for {@link Action#CLASSIFY} rules
     * that resolve a {@link PlacementMode} (#126) — a classify rule
     * carries at most one of the two; {@code scopeGroup} empty =
     * everyone.
     */
    public record Rule(Selector selector, Action action,
            Optional<BlockClass> classification, Optional<PlacementMode> mode,
            Optional<String> scopeGroup) {}

    /** Selector kind; specificity ordering: id (0) &gt; tag (1) &gt; namespace (2). */
    public sealed interface Selector {

        int specificity();

        boolean matches(String blockId, TagLookup tags);

        /** Audit text: the rule that fired (§33.9 logs player AND block). */
        String describe();
    }

    /** Exact block id ({@code namespace:path}). */
    public record IdSelector(String id) implements Selector {

        @Override
        public int specificity() {
            return 0;
        }

        @Override
        public boolean matches(String blockId, TagLookup tags) {
            return id.equals(blockId);
        }

        @Override
        public String describe() {
            return "id " + id;
        }
    }

    /** Block tag in identifier form ({@code namespace:path}); membership via the lookup. */
    public record TagSelector(String tagKey) implements Selector {

        @Override
        public int specificity() {
            return 1;
        }

        @Override
        public boolean matches(String blockId, TagLookup tags) {
            return tags.contains(tagKey, blockId);
        }

        @Override
        public String describe() {
            return "tag " + tagKey;
        }
    }

    /** Every block of a mod namespace ({@code namespace:}). */
    public record NamespaceSelector(String namespace) implements Selector {

        @Override
        public int specificity() {
            return 2;
        }

        @Override
        public boolean matches(String blockId, TagLookup tags) {
            return blockId.startsWith(namespace + ":");
        }

        @Override
        public String describe() {
            return "namespace " + namespace;
        }
    }

    /**
     * Tag membership: the server wires the live registry (§33.10 — the
     * server's registry, never the client's claim); unit tests fake it.
     */
    @FunctionalInterface
    public interface TagLookup {

        boolean contains(String tagKey, String blockId);
    }

    /**
     * Evaluation outcome for one block id (§33.10: the server decides;
     * the client is told, never trusted). Sealed so no rule reference
     * can be null on an allow.
     */
    public sealed interface Decision {

        record Allowed(String blockId) implements Decision {}

        record Denied(Rule rule, String blockId) implements Decision {}

        default boolean allowed() {
            return this instanceof Allowed;
        }
    }

    /**
     * Conservative default deny seeds (§33.3): command-style blocks and
     * technical blocks with no item form and no normal way to place
     * them. These seed the §26.1 {@code blocks.deny_ids} config default
     * (origin: this list — editing the file, or adding an allow rule,
     * re-enables any of them; AGENTS L86 "limits from configuration").
     */
    public static final List<String> DEFAULT_DENY_IDS = List.of(
            "minecraft:command_block",
            "minecraft:chain_command_block",
            "minecraft:repeating_command_block",
            "minecraft:structure_block",
            "minecraft:jigsaw",
            "minecraft:structure_void",
            "minecraft:cave_air",
            "minecraft:void_air");

    private BlockPolicy() {}

    /**
     * Parses one enforcement-list entry (deny/allow lists): an optional
     * {@code @group:} scope prefix plus a selector. Empty when
     * malformed — the wiring layer warns and skips (§26.1: config is
     * validated on load, bad entries never crash a request).
     */
    public static Optional<Rule> parseEnforcementEntry(String entry, Action action) {
        return parse(entry, action, Optional.empty(), Optional.empty());
    }

    /**
     * Parses one {@code blocks.policy_overrides} entry:
     * {@code <selector>=<CLASS>} or {@code <selector>=MODE:<name>} (#126,
     * §33.8). A classify rule carries exactly one of classification/mode.
     */
    public static Optional<Rule> parseClassificationEntry(String entry) {
        int split = entry.indexOf('=');
        if (split < 0) {
            return Optional.empty();
        }
        String selectorPart = entry.substring(0, split);
        String value = entry.substring(split + 1);
        if (value.regionMatches(true, 0, "MODE:", 0, 5)) {
            Optional<PlacementMode> mode = PlacementMode.parse(value.substring(5));
            if (mode.isEmpty()) {
                // Unknown or empty mode name — malformed, warn-and-skip
                // (§26.1), never crash a request.
                return Optional.empty();
            }
            return parse(selectorPart, Action.CLASSIFY, Optional.empty(), mode);
        }
        Optional<BlockClass> classification = parseClass(value);
        if (classification.isEmpty()) {
            return Optional.empty();
        }
        return parse(selectorPart, Action.CLASSIFY, classification, Optional.empty());
    }

    /** Parses a {@link BlockClass} name (case-insensitive); empty when unknown. */
    public static Optional<BlockClass> parseClass(String name) {
        try {
            return Optional.of(BlockClass.valueOf(name.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static Optional<Rule> parse(String entry, Action action,
            Optional<BlockClass> classification, Optional<PlacementMode> mode) {
        String rest = entry.trim();
        String scope = "";
        if (rest.startsWith("@")) {
            int scopeEnd = rest.indexOf(':');
            if (scopeEnd <= 1) {
                // "@group:" with an empty group name, or a bare "@word"
                // with no selector — malformed (§26.1 warn-and-skip).
                return Optional.empty();
            }
            scope = rest.substring(1, scopeEnd);
            rest = rest.substring(scopeEnd + 1);
        }
        Selector selector;
        if (rest.startsWith("#")) {
            String tagKey = rest.substring(1);
            if (!tagKey.contains(":")) {
                return Optional.empty();
            }
            selector = new TagSelector(tagKey);
        } else if (rest.endsWith(":")) {
            String namespace = rest.substring(0, rest.length() - 1);
            if (namespace.isEmpty() || namespace.contains(":")) {
                return Optional.empty();
            }
            selector = new NamespaceSelector(namespace);
        } else if (rest.contains(":")) {
            selector = new IdSelector(rest);
        } else {
            return Optional.empty();
        }
        Optional<String> scopeGroup = scope.isEmpty() ? Optional.empty() : Optional.of(scope);
        return Optional.of(new Rule(selector, action, classification, mode, scopeGroup));
    }

    /**
     * Enforcement decision for one block id: the most specific matching
     * rule wins; ties at one specificity are DENY (fail-closed); no
     * matching rule = allowed (deny lists carry the denials).
     */
    public static Decision decide(String blockId, List<Rule> rules, TagLookup tags,
            Predicate<String> hasGroup) {
        Decision result = new Decision.Allowed(blockId);
        int bestSpec = Integer.MAX_VALUE;
        int bestScopeRank = -1;
        for (Rule rule : rules) {
            if (rule.action() == Action.CLASSIFY) {
                continue;
            }
            if (!appliesTo(rule, hasGroup) || !rule.selector().matches(blockId, tags)) {
                continue;
            }
            int spec = rule.selector().specificity();
            int scopeRank = rule.scopeGroup().isEmpty() ? 0 : 1;
            boolean deny = rule.action() == Action.DENY;
            boolean better = spec < bestSpec
                    || (spec == bestSpec && scopeRank > bestScopeRank)
                    // Full-equality tie: a DENY replaces an Allowed best
                    // (fail-closed, order-independent); an existing Denied
                    // best keeps config order (first deny wins).
                    || (spec == bestSpec && scopeRank == bestScopeRank && deny
                            && result.allowed());
            if (better) {
                bestSpec = spec;
                bestScopeRank = scopeRank;
                result = deny ? new Decision.Denied(rule, blockId) : new Decision.Allowed(blockId);
            }
        }
        return result;
    }

    /**
     * Classification for one block id: the most specific matching
     * override wins, else the conservative default ({@link
     * #DEFAULT_DENY_IDS} seeds classify {@link BlockClass#TECHNICAL}).
     * Enforcement rules never classify.
     */
    public static BlockClass classify(String blockId, List<Rule> rules, TagLookup tags,
            Predicate<String> hasGroup) {
        BlockClass result = defaultClassify(blockId);
        int bestSpec = Integer.MAX_VALUE;
        int bestScopeRank = -1;
        for (Rule rule : rules) {
            if (rule.action() != Action.CLASSIFY || rule.classification().isEmpty()) {
                // Mode-only classify rules (#126) are invisible here.
                continue;
            }
            if (!appliesTo(rule, hasGroup) || !rule.selector().matches(blockId, tags)) {
                continue;
            }
            int spec = rule.selector().specificity();
            int scopeRank = rule.scopeGroup().isEmpty() ? 0 : 1;
            if (spec < bestSpec || (spec == bestSpec && scopeRank > bestScopeRank)) {
                bestSpec = spec;
                bestScopeRank = scopeRank;
                result = rule.classification().orElse(BlockClass.SAFE);
            }
        }
        return result;
    }

    /**
     * Placement mode for one block id (#126, §33.8): the most specific
     * matching mode rule wins — the same resolution as {@link #classify}
     * (scoped beats unscoped at equal specificity; full-equality ties
     * keep config order) — else empty, and the caller falls back to the
     * global default. Enforcement and classification rules never place;
     * mode rules never classify.
     */
    public static Optional<PlacementMode> resolveMode(String blockId, List<Rule> rules,
            TagLookup tags, Predicate<String> hasGroup) {
        Optional<PlacementMode> result = Optional.empty();
        int bestSpec = Integer.MAX_VALUE;
        int bestScopeRank = -1;
        for (Rule rule : rules) {
            if (rule.action() != Action.CLASSIFY || rule.mode().isEmpty()) {
                continue;
            }
            if (!appliesTo(rule, hasGroup) || !rule.selector().matches(blockId, tags)) {
                continue;
            }
            int spec = rule.selector().specificity();
            int scopeRank = rule.scopeGroup().isEmpty() ? 0 : 1;
            if (spec < bestSpec || (spec == bestSpec && scopeRank > bestScopeRank)) {
                bestSpec = spec;
                bestScopeRank = scopeRank;
                result = rule.mode();
            }
        }
        return result;
    }

    /** The conservative default classification (§33.3 seeds; everything else SAFE). */
    public static BlockClass defaultClassify(String blockId) {
        return DEFAULT_DENY_IDS.contains(blockId) ? BlockClass.TECHNICAL : BlockClass.SAFE;
    }

    private static boolean appliesTo(Rule rule, Predicate<String> hasGroup) {
        return rule.scopeGroup().isEmpty() || hasGroup.test(rule.scopeGroup().get());
    }
}
