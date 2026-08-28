package ru.gardenxas.effectengine.data.expr;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Recursive-descent parser for the infix notation.
 *
 * <pre>
 *   strength * 2.5 + endurance * 1.5
 *   clamp(strength * 3, 10, 200)
 *   if(race == 1, strength * 4, strength * 2)
 *   curve(level, [1,10], [20,60], [40,150])
 * </pre>
 *
 * Precedence (low to high): || , && , comparison , + - , * / % , unary - ! , ^ , call/paren.
 * Only the function names known to {@link Expr} are callable; there is no scripting.
 */
final class ExprLang {

    private final String src;
    private int pos;

    private ExprLang(String src) {
        this.src = src;
    }

    static Expr parse(String text) {
        if (text == null || text.isBlank()) {
            throw new ExprException("", "empty expression");
        }
        ExprLang p = new ExprLang(text);
        Expr e = p.or();
        p.ws();
        if (p.pos < p.src.length()) {
            throw new ExprException("", "unexpected \"" + p.src.substring(p.pos) + "\" in \"" + text + "\"");
        }
        return e;
    }

    private Expr or() {
        Expr left = and();
        while (match("||")) {
            left = Expr.of(Expr.Op.OR, left, and());
        }
        return left;
    }

    private Expr and() {
        Expr left = comparison();
        while (match("&&")) {
            left = Expr.of(Expr.Op.AND, left, comparison());
        }
        return left;
    }

    private Expr comparison() {
        Expr left = sum();
        while (true) {
            if (match("==")) {
                left = Expr.of(Expr.Op.EQ, left, sum());
            } else if (match("!=")) {
                left = Expr.of(Expr.Op.NEQ, left, sum());
            } else if (match("<=")) {
                left = Expr.of(Expr.Op.LTE, left, sum());
            } else if (match(">=")) {
                left = Expr.of(Expr.Op.GTE, left, sum());
            } else if (match("<")) {
                left = Expr.of(Expr.Op.LT, left, sum());
            } else if (match(">")) {
                left = Expr.of(Expr.Op.GT, left, sum());
            } else {
                return left;
            }
        }
    }

    private Expr sum() {
        Expr left = product();
        while (true) {
            if (match("+")) {
                left = Expr.of(Expr.Op.ADD, left, product());
            } else if (matchMinus()) {
                left = Expr.of(Expr.Op.SUB, left, product());
            } else {
                return left;
            }
        }
    }

    private Expr product() {
        Expr left = unary();
        while (true) {
            if (match("*")) {
                left = Expr.of(Expr.Op.MUL, left, unary());
            } else if (match("/")) {
                left = Expr.of(Expr.Op.DIV, left, unary());
            } else if (match("%")) {
                left = Expr.of(Expr.Op.MOD, left, unary());
            } else {
                return left;
            }
        }
    }

    private Expr unary() {
        ws();
        if (match("-")) {
            return Expr.of(Expr.Op.NEG, unary());
        }
        if (match("!")) {
            return Expr.of(Expr.Op.NOT, unary());
        }
        if (match("+")) {
            return unary();
        }
        return power();
    }

    private Expr power() {
        Expr base = atom();
        ws();
        if (match("^")) {
            return Expr.of(Expr.Op.POW, base, unary());
        }
        return base;
    }

    private Expr atom() {
        ws();
        if (pos >= src.length()) {
            throw new ExprException("", "unexpected end of expression");
        }
        char c = src.charAt(pos);
        if (c == '(') {
            pos++;
            Expr e = or();
            expect(')');
            return e;
        }
        if (c == '[') {
            // bracketed pair used by curve/step points
            pos++;
            List<Expr> parts = new ArrayList<>();
            ws();
            if (src.charAt(pos) != ']') {
                parts.add(or());
                while (match(",")) {
                    parts.add(or());
                }
            }
            expect(']');
            return Expr.of(Expr.Op.POINT, parts);
        }
        if (Character.isDigit(c) || c == '.') {
            int start = pos;
            while (pos < src.length() && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '.')) {
                pos++;
            }
            if (pos < src.length() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
                int save = pos;
                pos++;
                if (pos < src.length() && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) {
                    pos++;
                }
                if (pos < src.length() && Character.isDigit(src.charAt(pos))) {
                    while (pos < src.length() && Character.isDigit(src.charAt(pos))) {
                        pos++;
                    }
                } else {
                    pos = save;
                }
            }
            String t = src.substring(start, pos);
            try {
                return Expr.number(Double.parseDouble(t));
            } catch (NumberFormatException e) {
                throw new ExprException("", "bad number \"" + t + "\"");
            }
        }
        if (Character.isLetter(c) || c == '_') {
            int start = pos;
            while (pos < src.length()
                    && (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '_'
                        || src.charAt(pos) == '.' || src.charAt(pos) == ':')) {
                pos++;
            }
            String word = src.substring(start, pos);
            ws();
            if (pos < src.length() && src.charAt(pos) == '(') {
                pos++;
                List<Expr> args = new ArrayList<>();
                ws();
                if (pos < src.length() && src.charAt(pos) == ')') {
                    pos++;
                } else {
                    args.add(or());
                    while (match(",")) {
                        args.add(or());
                    }
                    expect(')');
                }
                return call(word, args);
            }
            switch (word.toLowerCase(Locale.ROOT)) {
                case "true":
                    return Expr.number(1);
                case "false":
                    return Expr.number(0);
                case "pi":
                    return Expr.number(Math.PI);
                case "e":
                    return Expr.number(Math.E);
                default:
                    return Expr.variable(word, null);
            }
        }
        throw new ExprException("", "unexpected character '" + c + "' at position " + pos);
    }

    private Expr call(String name, List<Expr> args) {
        Expr.Op op;
        switch (name.toLowerCase(Locale.ROOT)) {
            case "min": op = Expr.Op.MIN; break;
            case "max": op = Expr.Op.MAX; break;
            case "avg": case "average": op = Expr.Op.AVG; break;
            case "abs": op = Expr.Op.ABS; break;
            case "sqrt": op = Expr.Op.SQRT; break;
            case "exp": op = Expr.Op.EXP; break;
            case "log": case "ln": op = Expr.Op.LOG; break;
            case "log10": op = Expr.Op.LOG10; break;
            case "floor": op = Expr.Op.FLOOR; break;
            case "ceil": op = Expr.Op.CEIL; break;
            case "round": op = Expr.Op.ROUND; break;
            case "trunc": op = Expr.Op.TRUNC; break;
            case "sign": op = Expr.Op.SIGN; break;
            case "clamp": op = Expr.Op.CLAMP; break;
            case "if": op = Expr.Op.IF; break;
            case "curve": case "lerp": op = Expr.Op.CURVE; break;
            case "step": case "piecewise": op = Expr.Op.STEP; break;
            case "percentof": op = Expr.Op.PERCENT_OF; break;
            case "not": op = Expr.Op.NOT; break;
            default:
                throw new ExprException("", "unknown function \"" + name + "\"");
        }
        if (op == Expr.Op.CLAMP && args.size() != 3) {
            throw new ExprException("", "clamp(value, min, max) needs 3 arguments, got " + args.size());
        }
        if (op == Expr.Op.IF && args.size() < 2) {
            throw new ExprException("", "if(condition, then, else) needs at least 2 arguments");
        }
        return Expr.of(op, args);
    }

    private void expect(char c) {
        ws();
        if (pos >= src.length() || src.charAt(pos) != c) {
            throw new ExprException("", "expected '" + c + "' at position " + pos + " in \"" + src + "\"");
        }
        pos++;
    }

    private boolean match(String token) {
        ws();
        if (src.startsWith(token, pos)) {
            // do not read "-" of "->"-like sequences or "<" of "<="
            if (token.length() == 1 && pos + 1 < src.length()) {
                char next = src.charAt(pos + 1);
                if ((token.equals("<") || token.equals(">") || token.equals("!")) && next == '=') {
                    return false;
                }
            }
            pos += token.length();
            return true;
        }
        return false;
    }

    private boolean matchMinus() {
        ws();
        if (pos < src.length() && src.charAt(pos) == '-') {
            pos++;
            return true;
        }
        return false;
    }

    private void ws() {
        while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) {
            pos++;
        }
    }
}
