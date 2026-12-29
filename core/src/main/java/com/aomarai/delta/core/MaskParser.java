package com.aomarai.delta.core;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * Text mask language parser (M15, #283): a hand-written recursive
 * descent parser for the mask command language (no ANTLR dependency in
 * core). Grammar (recovered from observed behavior):
 *
 * <pre>
 * mask      := maskElement
 * element   := offset '(' numeric ',' numeric ',' numeric ')' '{' element '}'
 *            | 'sky' | 'selected' | 'surface'
 *            | ('near'|'above'|'below'|'neighbor'|'adjacent'|'block') ('='|'!=') matchList
 *            | 'biome' ('='|'!=') matchList
 *            | ('x'|'y'|'z'|'angle') cmp numeric
 *            | '!' element | '(' element ')'
 *            | element ('&'|'&&'|'and') element
 *            | element ('|'|'||'|'or') element
 * numeric   := integer (('+'|'-'|'*'|'/'|'^') integer)*
 * </pre>
 *
 * <p>Invalid input raises {@link MaskParseException} (typed, §22.6
 * {@code E_MALFORMED}). Numeric expressions use integer arithmetic with
 * {@link Math#pow} only for {@code ^}; division truncates toward zero.
 */
@NullMarked
public final class MaskParser {

    /** Typed parse failure: the position and the offending token. */
    public static final class MaskParseException extends IllegalArgumentException {
        private final int position;

        public MaskParseException(int position, String message) {
            super("mask parse error at " + position + ": " + message);
            this.position = position;
        }

        public int position() {
            return position;
        }

        public ErrorCode code() {
            return ErrorCode.E_MALFORMED;
        }
    }

    private final String input;
    private int pos;

    private MaskParser(String input) {
        this.input = input;
    }

    /** Parse a mask command string into a {@link Mask} tree. */
    public static Mask parse(String text) {
        MaskParser parser = new MaskParser(text.toLowerCase(java.util.Locale.ROOT));
        Mask mask = parser.parseElement();
        parser.skipWs();
        if (parser.pos != parser.input.length()) {
            throw new MaskParseException(parser.pos, "trailing input");
        }
        return mask;
    }

    private Mask parseElement() {
        Mask left = parseUnary();
        while (true) {
            skipWs();
            if (peek("&&") || peek("and") || peek("&")) {
                consumeWord();
                left = new Mask.And(List.of(left, parseElement()));
            } else if (peek("||") || peek("or") || peek("|")) {
                consumeWord();
                left = new Mask.Or(List.of(left, parseElement()));
            } else {
                return left;
            }
        }
    }

    private Mask parseUnary() {
        skipWs();
        if (peek("!")) {
            pos++;
            return new Mask.Not(parseUnary());
        }
        if (peek("(")) {
            pos++;
            Mask inner = parseElement();
            expect(')');
            return inner;
        }
        if (peekWord("offset")) {
            pos += "offset".length();
            expect('(');
            int dx = parseNumeric();
            expect(',');
            int dy = parseNumeric();
            expect(',');
            int dz = parseNumeric();
            expect(')');
            expect('{');
            Mask child = parseElement();
            expect('}');
            return new Mask.Offset(child, dx, dy, dz);
        }
        if (peekWord("sky")) {
            pos += 3;
            return new Mask.World((c) -> c[1] > 200);
        }
        if (peekWord("selected")) {
            pos += 8;
            return new Mask.Always();
        }
        if (peekWord("surface")) {
            pos += 7;
            return new Mask.World((c) -> c[1] > 0);
        }
        if (peekWord("near") || peekWord("above") || peekWord("below") || peekWord("neighbor")
                || peekWord("adjacent")) {
            String kind = readWord();
            boolean negated = parseCmp();
            List<String> ids = parseMatchList();
            return switch (kind) {
                case "near" -> new Mask.Near(ids.isEmpty() ? 0 : Integer.parseInt(ids.get(0)));
                default -> new Mask.BlockCondition(ids, negated);
            };
        }
        if (peekWord("block") || peekWord("biome")) {
            readWord();
            boolean negated = parseCmp();
            return new Mask.BlockCondition(parseMatchList(), negated);
        }
        if (peekWord("x") || peekWord("y") || peekWord("z") || peekWord("angle")) {
            String axis = readWord();
            String cmp = readCmp();
            int value = parseNumeric();
            int index = switch (axis) {
                case "x" -> 0;
                case "y" -> 1;
                case "z" -> 2;
                default -> -1;
            };
            if (index < 0) {
                return new Mask.Angle(value);
            }
            return new Mask.Coordinate(c -> compare(c[index], cmp, value));
        }
        throw new MaskParseException(pos, "unexpected token");
    }

    private boolean parseCmp() {
        skipWs();
        if (peek("!=")) {
            pos += 2;
            return true;
        }
        if (peek("=")) {
            pos++;
            return false;
        }
        throw new MaskParseException(pos, "expected = or !=");
    }

    private String readCmp() {
        skipWs();
        for (String op : new String[]{"<=", ">=", "!=", "<", ">", "="}) {
            if (peek(op)) {
                pos += op.length();
                return op;
            }
        }
        throw new MaskParseException(pos, "expected comparison operator");
    }

    private List<String> parseMatchList() {
        skipWs();
        if (peek("[")) {
            pos++;
            List<String> ids = new ArrayList<>();
            while (true) {
                skipWs();
                if (peek("]")) {
                    pos++;
                    return List.copyOf(ids);
                }
                ids.add(readWord());
                skipWs();
                if (peek(",")) {
                    pos++;
                }
            }
        }
        List<String> single = new ArrayList<>();
        single.add(readWord());
        return List.copyOf(single);
    }

    private int parseNumeric() {
        int value = parseTerm();
        while (true) {
            skipWs();
            if (peek("+")) {
                pos++;
                value += parseTerm();
            } else if (peek("-")) {
                pos++;
                value -= parseTerm();
            } else {
                return value;
            }
        }
    }

    private int parseTerm() {
        int value = parsePower();
        while (true) {
            skipWs();
            if (peek("*")) {
                pos++;
                value *= parsePower();
            } else if (peek("/")) {
                pos++;
                int divisor = parsePower();
                if (divisor == 0) {
                    throw new MaskParseException(pos, "division by zero");
                }
                value /= divisor;
            } else {
                return value;
            }
        }
    }

    private int parsePower() {
        int base = readInteger();
        skipWs();
        if (peek("^")) {
            pos++;
            return (int) Math.pow(base, parsePower());
        }
        return base;
    }

    private int readInteger() {
        skipWs();
        int start = pos;
        if (peek("-")) {
            pos++;
        }
        while (pos < input.length() && Character.isDigit(input.charAt(pos))) {
            pos++;
        }
        if (pos == start || (pos == start + 1 && input.charAt(start) == '-')) {
            throw new MaskParseException(pos, "expected integer");
        }
        return Integer.parseInt(input.substring(start, pos));
    }

    private void expect(char c) {
        skipWs();
        if (pos >= input.length() || input.charAt(pos) != c) {
            throw new MaskParseException(pos, "expected '" + c + "'");
        }
        pos++;
    }

    private void skipWs() {
        while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) {
            pos++;
        }
    }

    private boolean peek(String token) {
        skipWs();
        return input.startsWith(token, pos);
    }

    private boolean peekWord(String word) {
        skipWs();
        if (!input.startsWith(word, pos)) {
            return false;
        }
        int after = pos + word.length();
        return after >= input.length() || !Character.isLetterOrDigit(input.charAt(after));
    }

    private String readWord() {
        skipWs();
        int start = pos;
        while (pos < input.length() && (Character.isLetterOrDigit(input.charAt(pos)) || input.charAt(pos) == '_'
                || input.charAt(pos) == '.' || input.charAt(pos) == '-')) {
            pos++;
        }
        if (pos == start) {
            throw new MaskParseException(pos, "expected identifier");
        }
        return input.substring(start, pos);
    }

    private void consumeWord() {
        skipWs();
        if (peek("&&") || peek("||")) {
            pos += 2;
        } else if (peek("&") || peek("|")) {
            pos += 1;
        } else {
            pos += readWord().length();
        }
    }

    private static boolean compare(int actual, String op, int expected) {
        return switch (op) {
            case "<" -> actual < expected;
            case "<=" -> actual <= expected;
            case ">" -> actual > expected;
            case ">=" -> actual >= expected;
            case "!=" -> actual != expected;
            default -> actual == expected;
        };
    }
}
