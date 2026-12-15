package com.aomarai.delta.server;

import com.aomarai.delta.DeltaConfig;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.BlockClass;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.BlockPolicy;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.PlacementMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;

/**
 * Server-side block policy enforcement (§33.9, §6.4): turns the
 * delta-common.toml policy lists (§26.1 {@code blocks.*}) plus
 * addon-registered rules (§23.2) into core's pure model, evaluates
 * every block an op references against the LIVE registry, and rejects
 * denied blocks with the typed {@link ErrorCode#E_UNSUPPORTED_BLOCK}
 * (§22.6 "lists affected block types") before any state resolves. The
 * server never trusts the client's view of the rules (§33.9, §33.10):
 * enforcement runs here, server-side, on every channel.
 *
 * <p>The validation seam is {@link #checkTable}: every current channel
 * (command §19.5, network §20.5) reaches it through {@code
 * OpPipeline.plan}; future entry points (clipboard import, macros —
 * M7) inherit it by routing through the same pipeline. Undo
 * deliberately does NOT consult policy: an inverse was captured from
 * real world states at apply time (§8.1), and re-gating it would trap
 * past edits under later policy changes.
 *
 * <p>Config is read at use time (per op, #47 pattern): editing
 * delta-common.toml changes enforcement on the next request without a
 * restart. Rules are rebuilt per {@code checkTable} call — plan-time
 * work over a handful of entries, never an inner loop (AGENTS L74).
 */
public final class BlockPolicyEngine {

    /**
     * Addon-registered rules (§23.2): evaluated with config rules under
     * the same precedence; among fully equal rules the config order
     * wins (admin config stays authoritative over addon defaults).
     * Custom capture/restore handlers for tricky block entities (§9)
     * are a later seam — #125 lands the classification vocabulary.
     */
    private static final List<BlockPolicy.Rule> ADDON_RULES = new CopyOnWriteArrayList<>();

    /** Cap on enumerated denied ids in the rejection message (§26.1 bounded text). */
    private static final int MAX_LISTED = 8;

    private BlockPolicyEngine() {}

    /** §23.2 extension point: register a classification or enforcement rule. */
    public static void registerRule(BlockPolicy.Rule rule) {
        ADDON_RULES.add(rule);
    }

    /** One evaluation pass: the parsed rules plus the malformed-entry count. */
    record Ruleset(List<BlockPolicy.Rule> rules, int malformed) {}

    /** The §26.1 list values for one ruleset build (read at use time). */
    record PolicyLists(List<String> denyIds, List<String> denyTags, List<String> denyNamespaces,
            List<String> allowIds, List<String> allowTags, List<String> allowNamespaces,
            List<String> overrides) {

        static PolicyLists fromConfig() {
            return new PolicyLists(
                    new ArrayList<>(DeltaConfig.DENY_IDS.get()),
                    new ArrayList<>(DeltaConfig.DENY_TAGS.get()),
                    new ArrayList<>(DeltaConfig.DENY_NAMESPACES.get()),
                    new ArrayList<>(DeltaConfig.ALLOW_IDS.get()),
                    new ArrayList<>(DeltaConfig.ALLOW_TAGS.get()),
                    new ArrayList<>(DeltaConfig.ALLOW_NAMESPACES.get()),
                    new ArrayList<>(DeltaConfig.POLICY_OVERRIDES.get()));
        }
    }

    /**
     * Builds the ruleset: config lists + addon rules, each entry parsed
     * by core's single grammar source. Malformed entries are counted
     * and skipped (§26.1: config is validated on load — bad entries
     * never crash a request); the production wrapper warns once.
     */
    static Ruleset rulesFrom(PolicyLists lists, List<BlockPolicy.Rule> addonRules) {
        List<BlockPolicy.Rule> rules = new ArrayList<>();
        int malformed = 0;
        for (String entry : lists.denyIds()) {
            malformed += add(rules, entry, BlockPolicy.Action.DENY);
        }
        for (String entry : lists.denyTags()) {
            malformed += add(rules, entry, BlockPolicy.Action.DENY);
        }
        for (String entry : lists.denyNamespaces()) {
            malformed += add(rules, entry, BlockPolicy.Action.DENY);
        }
        for (String entry : lists.allowIds()) {
            malformed += add(rules, entry, BlockPolicy.Action.ALLOW);
        }
        for (String entry : lists.allowTags()) {
            malformed += add(rules, entry, BlockPolicy.Action.ALLOW);
        }
        for (String entry : lists.allowNamespaces()) {
            malformed += add(rules, entry, BlockPolicy.Action.ALLOW);
        }
        for (String entry : lists.overrides()) {
            malformed += addOverride(rules, entry);
        }
        rules.addAll(addonRules);
        return new Ruleset(List.copyOf(rules), malformed);
    }

    /** Production ruleset: config lists + addons; warns once on malformed entries. */
    private static Ruleset rulesFromConfig() {
        Ruleset ruleset = rulesFrom(PolicyLists.fromConfig(), ADDON_RULES);
        if (ruleset.malformed() > 0) {
            DeltaMod.LOGGER.warn("Delta block policy: {} malformed config entries skipped "
                    + "(§26.1 syntax: id, #namespace:tag, namespace:, @group:selector, "
                    + "selector=CLASS, selector=MODE:raw|smart|strict_events)", ruleset.malformed());
        }
        return ruleset;
    }

    private static int add(List<BlockPolicy.Rule> rules, String entry,
            BlockPolicy.Action action) {
        Optional<BlockPolicy.Rule> parsed =
                entry == null ? Optional.empty() : BlockPolicy.parseEnforcementEntry(entry, action);
        if (parsed.isEmpty()) {
            return 1;
        }
        rules.add(parsed.get());
        return 0;
    }

    private static int addOverride(List<BlockPolicy.Rule> rules, String entry) {
        Optional<BlockPolicy.Rule> parsed =
                entry == null ? Optional.empty() : BlockPolicy.parseClassificationEntry(entry);
        if (parsed.isEmpty()) {
            return 1;
        }
        rules.add(parsed.get());
        return 0;
    }

    /**
     * Registry-backed tag membership (§33.9 tag rules): the server's
     * own registry decides, never a client claim (§33.10). Lazily
     * initialized so headless unit tests that inject a fake lookup
     * never bootstrap the registries.
     */
    private static BlockPolicy.TagLookup registryTags() {
        return RegistryTags.INSTANCE;
    }

    private static final class RegistryTags implements BlockPolicy.TagLookup {

        static final RegistryTags INSTANCE = new RegistryTags();

        @Override
        public boolean contains(String tagKey, String blockId) {
            Identifier tagId = Identifier.tryParse(tagKey);
            Identifier id = Identifier.tryParse(blockId);
            if (tagId == null || id == null) {
                return false;
            }
            // containsKey first: BLOCK is a DefaultedRegistry whose
            // getValue can fall back — an unknown id must never match
            // (same idiom as BlockStateResolver).
            if (!BuiltInRegistries.BLOCK.containsKey(id)) {
                return false;
            }
            Block block = BuiltInRegistries.BLOCK.getValue(id);
            for (Holder<Block> holder : BuiltInRegistries.BLOCK
                    .getTagOrEmpty(TagKey.create(Registries.BLOCK, tagId))) {
                if (holder.value() == block) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Enforces policy over one op's descriptor table (§6.4 validation).
     * Throws {@link DeltaException} with {@link ErrorCode#E_UNSUPPORTED_BLOCK}
     * listing the denied ids and the rule that fired (§33.9 audit text,
     * §22.6 affected types); the enumeration is capped (§26.1 bounded
     * text). The descriptor table is deduplicated (Patch), so each id
     * is decided once.
     */
    static void checkTable(BlockDescriptor[] table, PolicySubject subject) {
        checkTable(table, subject, rulesFromConfig());
    }

    /** Test seam: an injected ruleset skips config loading (§21.9 headless). */
    static void checkTable(BlockDescriptor[] table, PolicySubject subject, Ruleset ruleset) {
        checkTable(table, subject, ruleset, registryTags());
    }

    /** Test seam: an injected ruleset AND tag lookup — zero Minecraft statics. */
    static void checkTable(BlockDescriptor[] table, PolicySubject subject, Ruleset ruleset,
            BlockPolicy.TagLookup tags) {
        List<String> denied = new ArrayList<>();
        for (BlockDescriptor descriptor : table) {
            BlockPolicy.Decision decision = BlockPolicy.decide(descriptor.name(),
                    ruleset.rules(), tags, subject.hasGroup());
            if (!decision.allowed()) {
                BlockPolicy.Decision.Denied hit = (BlockPolicy.Decision.Denied) decision;
                denied.add(hit.blockId() + " [" + hit.rule().selector().describe() + "]");
            }
        }
        if (!denied.isEmpty()) {
            throw new DeltaException(ErrorCode.E_UNSUPPORTED_BLOCK, describeDenied(denied));
        }
    }

    /**
     * Classification lookup for consumers (#126 placement modes, §33.3
     * UI toggles): overrides first, then the conservative §33.3
     * defaults. No actor context, so scoped overrides never apply here
     * — consumers read the general classification.
     */
    static BlockClass classify(String blockId) {
        Ruleset ruleset = rulesFromConfig();
        return BlockPolicy.classify(blockId, ruleset.rules(), registryTags(), group -> false);
    }

    /**
     * Placement-mode override for one block id (#126, §33.8): the
     * queryable seam UI2's picker badges will read. Config rules only,
     * no actor context — same stance as {@link #classify}: scoped mode
     * rules never bind the general resolution. Empty = no override;
     * the caller falls back to {@link #globalMode()}.
     */
    static Optional<PlacementMode> overrideMode(String blockId) {
        Ruleset ruleset = rulesFromConfig();
        return BlockPolicy.resolveMode(blockId, ruleset.rules(), registryTags(), group -> false);
    }

    /**
     * Global placement-mode default (§33.8): {@code blocks.placement_mode}
     * parsed at use time; an unknown value warns and falls back to RAW
     * (§26.1 warn-and-clamp — never crash a request).
     */
    static PlacementMode globalMode() {
        String configured = DeltaConfig.PLACEMENT_MODE.get();
        Optional<PlacementMode> parsed = PlacementMode.parse(configured);
        if (parsed.isEmpty()) {
            DeltaMod.LOGGER.warn("Delta config: blocks.placement_mode \"{}\" is not a valid "
                    + "mode (raw|smart|strict_events); falling back to raw (§33.8)", configured);
        }
        return parsed.orElse(PlacementMode.RAW);
    }

    /**
     * Per-descriptor placement modes for one patch (#126, §33.8): one
     * ruleset build per plan — never an inner loop (AGENTS L74) — and
     * per descriptor override-first-then-global. Plan-time work (submit
     * = use time, #47 pattern): the modes never enter the patch or the
     * wire (§50 op identity), so flipping a mode changes no op hash.
     * Undo never consults this (§8.1: inverses restore captured states
     * exactly — raw by construction).
     */
    static PlacementMode[] modesFor(BlockDescriptor[] table) {
        Ruleset ruleset = rulesFromConfig();
        PlacementMode global = globalMode();
        PlacementMode[] modes = new PlacementMode[table.length];
        for (int i = 0; i < table.length; i++) {
            modes[i] = BlockPolicy.resolveMode(table[i].name(), ruleset.rules(),
                    registryTags(), group -> false).orElse(global);
        }
        return modes;
    }

    /**
     * Unsafe-placement check (#126, §33.8, §9.1): every distinct id in
     * the table classified against the ruleset; ids resolving
     * {@link BlockClass#UNSAFE} are policy-controlled. Exactly one
     * field is set when unsafe ids exist: {@code rejectMessage} (block
     * stance — typed rejection text, §22.6 lists affected types) or
     * {@code warningArgument} (raw stance — capped id list for the
     * visible §22.7 warning). Both null = no unsafe ids.
     */
    record UnsafeCheck(String rejectMessage, String warningArgument) {}

    static UnsafeCheck checkUnsafe(BlockDescriptor[] table) {
        return checkUnsafe(table, rulesFromConfig(), registryTags(), unsafePolicyRejects());
    }

    /** Test seam: injected ruleset, tag lookup and stance — zero MC statics. */
    static UnsafeCheck checkUnsafe(BlockDescriptor[] table, Ruleset ruleset,
            BlockPolicy.TagLookup tags, boolean rejectUnsafe) {
        List<String> unsafe = new ArrayList<>();
        for (BlockDescriptor descriptor : table) {
            String name = descriptor.name();
            if (!unsafe.contains(name) && BlockPolicy.classify(name, ruleset.rules(),
                    tags, group -> false) == BlockClass.UNSAFE) {
                unsafe.add(name);
            }
        }
        if (unsafe.isEmpty()) {
            return new UnsafeCheck(null, null);
        }
        if (rejectUnsafe) {
            return new UnsafeCheck(describeUnsafe(unsafe), null);
        }
        return new UnsafeCheck(null, cappedIds(unsafe));
    }

    /**
     * {@code blocks.unsafe_policy} (§33.8): "raw" places unsafe blocks
     * raw with a visible warning; anything else — including an unknown
     * value, which warns — rejects (fail-closed: "blocked by default").
     */
    private static boolean unsafePolicyRejects() {
        String policy = DeltaConfig.UNSAFE_POLICY.get().trim().toLowerCase(Locale.ROOT);
        if (policy.equals("raw")) {
            return false;
        }
        if (!policy.equals("block")) {
            DeltaMod.LOGGER.warn("Delta config: blocks.unsafe_policy \"{}\" is not block|raw; "
                    + "falling back to block (fail-closed, §33.8)", policy);
        }
        return true;
    }

    private static String describeDenied(List<String> denied) {
        StringBuilder text = new StringBuilder("policy denied ").append(denied.size())
                .append(" block type(s): ");
        appendCapped(text, denied);
        return text.toString();
    }

    private static String describeUnsafe(List<String> unsafe) {
        StringBuilder text = new StringBuilder("policy denied unsafe placement for ")
                .append(unsafe.size()).append(" block type(s): ");
        appendCapped(text, unsafe);
        return text.toString();
    }

    /** The raw-stance warning argument: capped ids, §26.1 bounded text. */
    static String cappedIds(List<String> ids) {
        StringBuilder text = new StringBuilder();
        appendCapped(text, ids);
        return text.toString();
    }

    private static void appendCapped(StringBuilder text, List<String> values) {
        int listed = Math.min(values.size(), MAX_LISTED);
        for (int i = 0; i < listed; i++) {
            if (i > 0) {
                text.append(", ");
            }
            text.append(values.get(i));
        }
        if (values.size() > listed) {
            text.append(", +").append(values.size() - listed).append(" more");
        }
    }
}
