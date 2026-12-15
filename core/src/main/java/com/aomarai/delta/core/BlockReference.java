package com.aomarai.delta.core;

import java.util.Arrays;
import org.jspecify.annotations.NullMarked;

/**
 * The block reference data model (§33.4): the four kinds — exact, tag,
 * constrained, namespace mask — plus the missing-preservation rule. A
 * reference is pure data: it never validates against a registry, so an
 * unknown reference (a block from a mod that is not installed) is
 * preserved as-is and never dropped silently (§33.4 :4929-4930, §20.2);
 * resolution to concrete states happens server-side at plan time and
 * client-side for preview (§33.4 :4926-4928), against the registry —
 * this type stores references, never states.
 *
 * <p>A reference never enumerates a block's states (§33.4 :4931-4932):
 * a {@link Constrained} reference stores property constraints, and
 * resolution expands them — the combinations are never stored.
 *
 * <p>Serialization (§33.4 :4923-4925) uses the game's own block-state
 * string style — id with bracketed property values — with a tag prefix
 * for tags, so references are human-readable, diffable and consistent
 * with §20.2. Grammar (the single source; {@link #parse} enforces it):
 * <pre>
 *   exact:        namespace:path  |  namespace:path[key=value,...]
 *   tag:          #namespace:path
 *   constrained:  namespace:path[key=value,...]  ("*" = unconstrained value)
 *   namespace mask: namespace:*
 * </pre>
 * A fully constrained reference (no {@code *} values) serializes
 * identically to an exact state string and parses back as
 * {@link Exact} — resolution yields the same single state either way.
 * Property pairs serialize in canonical sorted-key order (§20.2, §21.9),
 * so any input pair order produces identical bytes.
 */
@NullMarked
public sealed interface BlockReference {

    /** The unconstrained-property marker inside a bracketed value. */
    String WILDCARD = "*";

    /** Maximum namespace length in UTF-8 bytes (a mask's namespace). */
    int MAX_NAMESPACE_BYTES = 64;

    /**
     * Maximum reference text length in characters — derived from the part
     * caps (name + 32 pairs of bounded key/value + separators), so a
     * well-formed reference always fits and hostile input is bounded
     * before any split allocates (hard rule 4).
     */
    int MAX_TEXT_LENGTH = BlockDescriptor.MAX_NAME_BYTES
            + 2 * BlockDescriptor.MAX_PROPERTIES * (BlockDescriptor.MAX_PROPERTY_BYTES + 2) + 64;

    /**
     * One exact block state (§20.2): the descriptor as-is. Bare ids carry
     * no properties and resolve to the block's canonical state.
     */
    record Exact(BlockDescriptor descriptor) implements BlockReference {

        public Exact {
            validateBlockId(descriptor.name(), "reference");
            String[] values = descriptor.rawPropertyValues();
            String[] keys = descriptor.rawPropertyKeys();
            for (int i = 0; i < keys.length; i++) {
                validatePropertyKey(keys[i]);
                // A "*" value would serialize into the constrained grammar
                // and parse back as a different kind — round-trip integrity
                // requires exact values to be wildcard-free.
                validateExactValue(values[i]);
            }
        }

        @Override
        public String serialize() {
            String name = descriptor.name();
            int count = descriptor.propertyCount();
            if (count == 0) {
                return name;
            }
            StringBuilder text = new StringBuilder(name.length() + 32 * count + 2);
            text.append(name).append('[');
            String[] keys = descriptor.rawPropertyKeys();
            String[] values = descriptor.rawPropertyValues();
            for (int i = 0; i < count; i++) {
                if (i > 0) {
                    text.append(',');
                }
                text.append(keys[i]).append('=').append(values[i]);
            }
            return text.append(']').toString();
        }
    }

    /**
     * A block tag ({@code #namespace:path}): membership is the registry's
     * (§33.4 resolution — the server's registry at plan time, the
     * client's synced data for preview; both must agree, §6.5). The tag
     * key may contain {@code /} in its path (tag namespaces are
     * hierarchical, e.g. {@code delta:tags/forbidden}).
     */
    record Tag(String tagKey) implements BlockReference {

        public Tag {
            validateTagKey(tagKey);
        }

        @Override
        public String serialize() {
            return "#" + tagKey;
        }
    }

    /**
     * A block with property constraints (§33.4): every listed property
     * must match, a {@code "*"} value leaves its property unconstrained,
     * and unlisted properties are free. Resolution expands the
     * constraints to concrete states — the reference itself stores only
     * the constraints, never the combinations (§33.4 :4931-4932).
     *
     * <p>Keys are canonically sorted (stable index sort, mirroring
     * {@link BlockDescriptor#of}), so equal constraint sets built in
     * different pair orders are equal and serialize identically.
     */
    record Constrained(String name, String[] keys, String[] values) implements BlockReference {

        /** Builds a canonical constrained reference from alternating pairs. */
        public static Constrained of(String name, String... keyValuePairs) {
            validateBlockId(name, "reference");
            if (keyValuePairs.length % 2 != 0) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "reference properties must be key-value pairs, got "
                                + keyValuePairs.length);
            }
            int count = keyValuePairs.length / 2;
            if (count > BlockDescriptor.MAX_PROPERTIES) {
                throw new DeltaException(ErrorCode.E_TOO_LARGE,
                        "reference properties exceed cap " + BlockDescriptor.MAX_PROPERTIES + ": "
                                + count);
            }
            Integer[] order = new Integer[count];
            for (int i = 0; i < count; i++) {
                order[i] = i;
            }
            final String[] snapshot = keyValuePairs;
            Arrays.sort(order, (a, b) -> snapshot[2 * a].compareTo(snapshot[2 * b]));
            String[] keys = new String[count];
            String[] values = new String[count];
            for (int i = 0; i < count; i++) {
                int source = 2 * order[i];
                keys[i] = snapshot[source];
                values[i] = snapshot[source + 1];
                validatePropertyKey(keys[i]);
                validateConstrainedValue(values[i]);
            }
            return new Constrained(name, keys, values);
        }

        /** Array components need value semantics (records default to identity). */
        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Constrained o)) {
                return false;
            }
            return name.equals(o.name) && Arrays.equals(keys, o.keys)
                    && Arrays.equals(values, o.values);
        }

        @Override
        public int hashCode() {
            int result = name.hashCode();
            for (int i = 0; i < keys.length; i++) {
                result = 31 * result + keys[i].hashCode();
                result = 31 * result + values[i].hashCode();
            }
            return result;
        }

        @Override
        public String serialize() {
            StringBuilder text = new StringBuilder(name.length() + 32 * keys.length + 2);
            text.append(name).append('[');
            for (int i = 0; i < keys.length; i++) {
                if (i > 0) {
                    text.append(',');
                }
                text.append(keys[i]).append('=').append(values[i]);
            }
            return text.append(']').toString();
        }
    }

    /**
     * Every block of a mod namespace ({@code namespace:*}) — mask and
     * picker consumption (§33.12: masks "by tag, by mod namespace").
     */
    record NamespaceMask(String namespace) implements BlockReference {

        public NamespaceMask {
            validateNamespace(namespace);
        }

        @Override
        public String serialize() {
            return namespace + ":*";
        }
    }

    /** This reference's game-style string (§33.4 :4923-4925). */
    String serialize();

    /**
     * Parses one reference string ({@link #serialize}'s inverse). Any
     * structural violation throws a typed {@link DeltaException}
     * (E_MALFORMED / E_TOO_LARGE, §22.6) — never a raw runtime error.
     * Parsing is strict: no trimming, no case folding — hostile or
     * malformed input is rejected, never guessed (§22.6). Unknown
     * references parse fine and are preserved as data (§33.4); registry
     * knowledge is never consulted here (core purity — resolution lives
     * server/client-side).
     */
    static BlockReference parse(String text) {
        if (text.isEmpty()) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "empty block reference");
        }
        if (text.length() > MAX_TEXT_LENGTH) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "block reference exceeds " + MAX_TEXT_LENGTH + " characters: "
                            + text.length());
        }
        if (text.charAt(0) == '#') {
            return new Tag(text.substring(1));
        }
        if (text.endsWith(":*")) {
            return new NamespaceMask(text.substring(0, text.length() - 2));
        }
        int open = text.indexOf('[');
        if (open < 0) {
            return new Exact(BlockDescriptor.of(text));
        }
        int close = text.lastIndexOf(']');
        if (open < 1 || close != text.length() - 1) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "malformed bracket syntax in reference: " + truncate(text));
        }
        String name = text.substring(0, open);
        String inner = text.substring(open + 1, close);
        if (inner.isEmpty()) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "reference has no property constraints: " + truncate(text));
        }
        String[] parts = inner.split(",", -1);
        String[] pairs = new String[parts.length * 2];
        boolean wild = false;
        for (int i = 0; i < parts.length; i++) {
            int eq = parts[i].indexOf('=');
            if (eq < 0) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "property without a value in reference: " + truncate(text));
            }
            String value = parts[i].substring(eq + 1);
            if (WILDCARD.equals(value)) {
                wild = true;
            }
            pairs[2 * i] = parts[i].substring(0, eq);
            pairs[2 * i + 1] = value;
        }
        // Per-part validation happens in the factory (keys sorted,
        // caps enforced, wildcards checked against the kind).
        return wild ? Constrained.of(name, pairs) : new Exact(BlockDescriptor.of(name, pairs));
    }

    // ---- grammar validation (single source for all four kinds) ----

    /** Resource-location namespace charset: {@code [a-z0-9._-]}. */
    private static boolean isNamespaceChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '_'
                || c == '-';
    }

    /** Resource-location path charset: namespace chars plus {@code /}. */
    private static boolean isPathChar(char c) {
        return isNamespaceChar(c) || c == '/';
    }

    private static void validateBlockId(String id, String what) {
        int colon = id.indexOf(':');
        if (colon <= 0 || colon == id.length() - 1 || id.indexOf(':', colon + 1) >= 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    what + " is not a namespace:path id: " + truncate(id));
        }
        for (int i = 0; i < colon; i++) {
            if (!isNamespaceChar(id.charAt(i))) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        what + " has an invalid namespace character: " + truncate(id));
            }
        }
        for (int i = colon + 1; i < id.length(); i++) {
            if (!isNamespaceChar(id.charAt(i))) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        what + " has an invalid path character (block ids do not take '/'): "
                                + truncate(id));
            }
        }
        int bytes = BlockDescriptor.utf8Length(id);
        if (bytes > BlockDescriptor.MAX_NAME_BYTES) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    what + " name exceeds " + BlockDescriptor.MAX_NAME_BYTES + " bytes: " + bytes);
        }
    }

    private static void validateTagKey(String tagKey) {
        int colon = tagKey.indexOf(':');
        if (colon <= 0 || colon == tagKey.length() - 1 || tagKey.indexOf(':', colon + 1) >= 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "tag key is not a namespace:path: " + truncate(tagKey));
        }
        for (int i = 0; i < colon; i++) {
            if (!isNamespaceChar(tagKey.charAt(i))) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "tag key has an invalid namespace character: " + truncate(tagKey));
            }
        }
        for (int i = colon + 1; i < tagKey.length(); i++) {
            if (!isPathChar(tagKey.charAt(i))) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "tag key has an invalid path character: " + truncate(tagKey));
            }
        }
        if (BlockDescriptor.utf8Length(tagKey) > BlockDescriptor.MAX_NAME_BYTES) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "tag key exceeds " + BlockDescriptor.MAX_NAME_BYTES + " bytes: "
                            + tagKey.length());
        }
    }

    private static void validateNamespace(String namespace) {
        if (namespace.isEmpty()) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "empty reference namespace");
        }
        for (int i = 0; i < namespace.length(); i++) {
            if (!isNamespaceChar(namespace.charAt(i))) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "namespace has an invalid character: " + truncate(namespace));
            }
        }
        if (BlockDescriptor.utf8Length(namespace) > MAX_NAMESPACE_BYTES) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "namespace exceeds " + MAX_NAMESPACE_BYTES + " bytes: "
                            + BlockDescriptor.utf8Length(namespace));
        }
    }

    /** Property key: non-empty, format-safe; never carries a wildcard. */
    private static void validatePropertyKey(String key) {
        validatePairText(key, "property key");
        if (key.contains(WILDCARD)) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "property key must not contain the wildcard: " + truncate(key));
        }
    }

    /** Exact-kind value: wildcard-free (round-trip integrity, §33.4). */
    private static void validateExactValue(String value) {
        validatePairText(value, "property value");
        if (value.contains(WILDCARD)) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "wildcard values are constrained-only (round-trip integrity): "
                            + truncate(value));
        }
    }

    /** Constrained-kind value: {@code *} alone is the unconstrained marker. */
    private static void validateConstrainedValue(String value) {
        validatePairText(value, "property value");
        if (value.contains(WILDCARD) && !WILDCARD.equals(value)) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "wildcard must be the whole value: " + truncate(value));
        }
    }

    private static void validatePairText(String text, String what) {
        if (text.isEmpty()) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "empty " + what + " in block reference");
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ',' || c == '[' || c == ']' || c == '=' || Character.isWhitespace(c)) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        what + " contains a format-breaking character: " + truncate(text));
            }
        }
        if (BlockDescriptor.utf8Length(text) > BlockDescriptor.MAX_PROPERTY_BYTES) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    what + " exceeds " + BlockDescriptor.MAX_PROPERTY_BYTES + " bytes");
        }
    }

    private static String truncate(String text) {
        return text.length() > 64 ? text.substring(0, 64) + "..." : text;
    }
}
