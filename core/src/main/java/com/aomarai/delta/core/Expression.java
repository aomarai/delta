package com.aomarai.delta.core;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * Safe expression evaluator (M12, #234): a tiny recursive-descent
 * parser for the script brush — arithmetic, unary minus, parentheses,
 * and the functions {@code sin}, {@code cos}, {@code abs}, {@code min},
 * {@code max}, {@code noise}. Variables: {@code x}, {@code y},
 * {@code z}, {@code r} (distance from center), {@code falloff}.
 * No reflection, no I/O: the script only computes a number.
 * Parsing builds an immutable tree; {@link #evaluate} walks it.
 */
@NullMarked
public final class Expression {

    /** Evaluation context. */
    public record Context(double x, double y, double z, double r, double falloff) {}

    private sealed interface Node {
        double eval(Context ctx);
    }

    private record Num(double value) implements Node {
        @Override public double eval(Context ctx) {
            return value;
        }
    }

    private record Var(String name) implements Node {
        @Override public double eval(Context ctx) {
            return switch (name) {
                case "x" -> ctx.x();
                case "y" -> ctx.y();
                case "z" -> ctx.z();
                case "r" -> ctx.r();
                case "falloff" -> ctx.falloff();
                default -> throw new IllegalArgumentException("unknown variable: " + name);
            };
        }
    }

    private record Bin(String op, Node left, Node right) implements Node {
        @Override public double eval(Context ctx) {
            double l = left.eval(ctx);
            double r = right.eval(ctx);
            return switch (op) {
                case "+" -> l + r;
                case "-" -> l - r;
                case "*" -> l * r;
                case "/" -> l / r;
                case ">" -> l > r ? 1.0 : 0.0;
                case "<" -> l < r ? 1.0 : 0.0;
                case ">=" -> l >= r ? 1.0 : 0.0;
                case "<=" -> l <= r ? 1.0 : 0.0;
                case "==" -> l == r ? 1.0 : 0.0;
                case "!=" -> l != r ? 1.0 : 0.0;
                default -> throw new IllegalArgumentException("unknown operator: " + op);
            };
        }
    }

    private record Neg(Node inner) implements Node {
        @Override public double eval(Context ctx) {
            return -inner.eval(ctx);
        }
    }

    private record Call(String name, List<Node> args) implements Node {
        @Override public double eval(Context ctx) {
            return switch (name) {
                case "sin" -> Math.sin(oneArg(ctx));
                case "cos" -> Math.cos(oneArg(ctx));
                case "abs" -> Math.abs(oneArg(ctx));
                case "noise" -> Noise.noise2(oneArg(ctx), oneArg(ctx), 0);
                case "min" -> Math.min(twoArgs(ctx)[0], twoArgs(ctx)[1]);
                case "max" -> Math.max(twoArgs(ctx)[0], twoArgs(ctx)[1]);
                default -> throw new IllegalArgumentException("unknown function: " + name);
            };
        }

        private double oneArg(Context ctx) {
            if (args.size() != 1) {
                throw new IllegalArgumentException("expected 1 argument");
            }
            return args.get(0).eval(ctx);
        }

        private double[] twoArgs(Context ctx) {
            if (args.size() != 2) {
                throw new IllegalArgumentException("expected 2 arguments");
            }
            return new double[]{args.get(0).eval(ctx), args.get(1).eval(ctx)};
        }
    }

    private final Node root;

    private Expression(Node root) {
        this.root = root;
    }

    /** Parse {@code source}; throws IllegalArgumentException on bad syntax. */
    public static Expression parse(String source) {
        Parser parser = new Parser(lex(source));
        Node root = parser.parseComparison();
        if (parser.peek().kind() != Kind.END) {
            throw new IllegalArgumentException("trailing tokens in expression");
        }
        return new Expression(root);
    }

    public double evaluate(Context ctx) {
        return root.eval(ctx);
    }

    private enum Kind { NUM, VAR, OP, FUNC, LPAREN, RPAREN, COMMA, END }

    private record Token(Kind kind, String text) {}

    private static final class Parser {
        private final List<Token> tokens;
        private int pos;

        Parser(List<Token> tokens) {
            this.tokens = tokens;
        }

        Token peek() {
            return tokens.get(pos);
        }

        Token next() {
            return tokens.get(pos++);
        }

        Node parseExpr() {
            Node left = parseTerm();
            while (peek().kind() == Kind.OP && (peek().text().equals("+") || peek().text().equals("-"))) {
                String op = next().text();
                left = new Bin(op, left, parseTerm());
            }
            return left;
        }

        Node parseComparison() {
            Node left = parseExpr();
            while (peek().kind() == Kind.OP && isComparison(peek().text())) {
                String op = next().text();
                left = new Bin(op, left, parseExpr());
            }
            return left;
        }

        private boolean isComparison(String text) {
            return text.equals(">") || text.equals("<") || text.equals(">=")
                    || text.equals("<=") || text.equals("==") || text.equals("!=");
        }

        private Node parseTerm() {
            Node left = parseFactor();
            while (peek().kind() == Kind.OP && (peek().text().equals("*") || peek().text().equals("/"))) {
                String op = next().text();
                left = new Bin(op, left, parseFactor());
            }
            return left;
        }

        private Node parseFactor() {
            Token t = next();
            switch (t.kind()) {
                case NUM -> {
                    return new Num(Double.parseDouble(t.text()));
                }
                case VAR -> {
                    return new Var(t.text());
                }
                case FUNC -> {
                    expect(Kind.LPAREN);
                    List<Node> args = new ArrayList<>();
                    if (peek().kind() != Kind.RPAREN) {
                        args.add(parseExpr());
                        while (peek().kind() == Kind.COMMA) {
                            next();
                            args.add(parseExpr());
                        }
                    }
                    expect(Kind.RPAREN);
                    return new Call(t.text(), List.copyOf(args));
                }
            case LPAREN -> {
                Node inner = parseComparison();
                expect(Kind.RPAREN);
                return inner;
            }
                case OP -> {
                    if (t.text().equals("-")) {
                        return new Neg(parseFactor());
                    }
                    throw new IllegalArgumentException("unexpected operator: " + t.text());
                }
                default -> throw new IllegalArgumentException("unexpected token: " + t.text());
            }
        }

        private void expect(Kind kind) {
            if (next().kind() != kind) {
                throw new IllegalArgumentException("expected " + kind);
            }
        }
    }

    private static List<Token> lex(String source) {
        List<Token> out = new ArrayList<>();
        int i = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (Character.isDigit(c) || c == '.') {
                int start = i;
                while (i < source.length()
                        && (Character.isDigit(source.charAt(i)) || source.charAt(i) == '.')) {
                    i++;
                }
                out.add(new Token(Kind.NUM, source.substring(start, i)));
            } else if (Character.isLetter(c)) {
                int start = i;
                while (i < source.length() && Character.isLetter(source.charAt(i))) {
                    i++;
                }
                String word = source.substring(start, i);
                if (word.equals("x") || word.equals("y") || word.equals("z")
                        || word.equals("r") || word.equals("falloff")) {
                    out.add(new Token(Kind.VAR, word));
                } else {
                    out.add(new Token(Kind.FUNC, word));
                }
            } else if (c == '(') {
                out.add(new Token(Kind.LPAREN, "("));
                i++;
            } else if (c == ')') {
                out.add(new Token(Kind.RPAREN, ")"));
                i++;
            } else if (c == ',') {
                out.add(new Token(Kind.COMMA, ","));
                i++;
            } else if ((c == '>' || c == '<' || c == '=' || c == '!')
                    && i + 1 < source.length() && source.charAt(i + 1) == '=') {
                out.add(new Token(Kind.OP, source.substring(i, i + 2)));
                i += 2;
            } else {
                out.add(new Token(Kind.OP, String.valueOf(c)));
                i++;
            }
        }
        out.add(new Token(Kind.END, ""));
        return out;
    }
}
