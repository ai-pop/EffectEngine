package ru.gardenxas.effectengine.data.expr;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Arithmetic tree behind every configurable number in weight_rules.json.
 *
 * <p>Two equivalent notations are accepted everywhere an expression is expected:
 * <pre>
 *   "capacity": "strength * 2.5 + endurance * 1.5"                 infix, parsed by ExprLang
 *   "capacity": {"operation":"add","values":[ ... ]}               explicit JSON tree
 * </pre>
 *
 * <p>There is no scripting engine: only the operations declared in {@link Op} can ever execute,
 * so a data pack cannot run arbitrary code on the server.
 */
public final class Expr {

    public enum Op {
        NUMBER, VARIABLE,
        ADD, SUB, MUL, DIV, MOD, POW, NEG,
        ABS, SQRT, EXP, LOG, LOG10, FLOOR, CEIL, ROUND, TRUNC, SIGN,
        MIN, MAX, AVG,
        EQ, NEQ, LT, LTE, GT, GTE, AND, OR, NOT,
        IF, CLAMP, CURVE, STEP, PERCENT_OF, POINT
    }

    private final Op op;
    private final double literal;
    private final String name;
    private final Double fallback;
    private final List<Expr> args;

    private Expr(Op op, double literal, String name, Double fallback, List<Expr> args) {
        this.op = op;
        this.literal = literal;
        this.name = name;
        this.fallback = fallback;
        this.args = args;
    }

    public static Expr number(double v) {
        return new Expr(Op.NUMBER, v, null, null, List.of());
    }

    public static Expr variable(String n, Double fallback) {
        return new Expr(Op.VARIABLE, 0, n, fallback, List.of());
    }

    public static Expr of(Op op, List<Expr> args) {
        return new Expr(op, 0, null, null, List.copyOf(args));
    }

    public static Expr of(Op op, Expr... args) {
        return new Expr(op, 0, null, null, List.of(args));
    }

    public Op op() {
        return op;
    }

    public List<Expr> args() {
        return args;
    }

    // ------------------------------------------------------------------ evaluation

    /**
     * Значение формулы без переменных.
     *
     * <p>Нужно там, где число требуется до появления сущности — например при регистрации
     * атрибутного модификатора в реестре. Любая переменная в такой формуле даст 0.
     */
    public double evalConstant() {
        return eval(new EvalContext());
    }

    public double eval(EvalContext ctx) {
        double r = evalRaw(ctx);
        if (Double.isNaN(r) || Double.isInfinite(r)) {
            return 0;
        }
        return r;
    }

    private double evalRaw(EvalContext ctx) {
        switch (op) {
            case NUMBER:
                return literal;
            case VARIABLE:
                return ctx.variable(name, fallback);
            case ADD: {
                double s = 0;
                for (Expr e : args) {
                    s += e.eval(ctx);
                }
                return s;
            }
            case MUL: {
                double s = 1;
                for (Expr e : args) {
                    s *= e.eval(ctx);
                }
                return s;
            }
            case SUB:
                return arg(0, ctx) - arg(1, ctx);
            case DIV: {
                double d = arg(1, ctx);
                return d == 0 ? 0 : arg(0, ctx) / d;
            }
            case MOD: {
                double d = arg(1, ctx);
                return d == 0 ? 0 : arg(0, ctx) % d;
            }
            case POW:
                return Math.pow(arg(0, ctx), arg(1, ctx));
            case NEG:
                return -arg(0, ctx);
            case ABS:
                return Math.abs(arg(0, ctx));
            case SQRT: {
                double v = arg(0, ctx);
                return v <= 0 ? 0 : Math.sqrt(v);
            }
            case EXP:
                return Math.exp(arg(0, ctx));
            case LOG: {
                double v = arg(0, ctx);
                return v <= 0 ? 0 : Math.log(v);
            }
            case LOG10: {
                double v = arg(0, ctx);
                return v <= 0 ? 0 : Math.log10(v);
            }
            case FLOOR:
                return Math.floor(arg(0, ctx));
            case CEIL:
                return Math.ceil(arg(0, ctx));
            case ROUND:
                return Math.round(arg(0, ctx));
            case TRUNC:
                return (long) arg(0, ctx);
            case SIGN:
                return Math.signum(arg(0, ctx));
            case MIN: {
                double s = Double.MAX_VALUE;
                for (Expr e : args) {
                    s = Math.min(s, e.eval(ctx));
                }
                return args.isEmpty() ? 0 : s;
            }
            case MAX: {
                double s = -Double.MAX_VALUE;
                for (Expr e : args) {
                    s = Math.max(s, e.eval(ctx));
                }
                return args.isEmpty() ? 0 : s;
            }
            case AVG: {
                if (args.isEmpty()) {
                    return 0;
                }
                double s = 0;
                for (Expr e : args) {
                    s += e.eval(ctx);
                }
                return s / args.size();
            }
            case EQ:
                return bool(arg(0, ctx) == arg(1, ctx));
            case NEQ:
                return bool(arg(0, ctx) != arg(1, ctx));
            case LT:
                return bool(arg(0, ctx) < arg(1, ctx));
            case LTE:
                return bool(arg(0, ctx) <= arg(1, ctx));
            case GT:
                return bool(arg(0, ctx) > arg(1, ctx));
            case GTE:
                return bool(arg(0, ctx) >= arg(1, ctx));
            case AND: {
                for (Expr e : args) {
                    if (e.eval(ctx) == 0) {
                        return 0;
                    }
                }
                return 1;
            }
            case OR: {
                for (Expr e : args) {
                    if (e.eval(ctx) != 0) {
                        return 1;
                    }
                }
                return 0;
            }
            case NOT:
                return bool(arg(0, ctx) == 0);
            case IF:
                return arg(0, ctx) != 0 ? arg(1, ctx) : (args.size() > 2 ? arg(2, ctx) : 0);
            case CLAMP: {
                double v = arg(0, ctx);
                double lo = arg(1, ctx);
                double hi = arg(2, ctx);
                return Math.max(lo, Math.min(hi, v));
            }
            case POINT:
                return args.isEmpty() ? 0 : args.get(args.size() - 1).eval(ctx);
            case CURVE:
                return curve(ctx);
            case STEP:
                return step(ctx);
            case PERCENT_OF: {
                double of = arg(1, ctx);
                return of == 0 ? 0 : arg(0, ctx) * 100 / of;
            }
            default:
                return 0;
        }
    }

    /**
     * Flattens the argument list so that curve(v, [10,1], [25,2]) and
     * curve(v, 10, 1, 25, 2) are the same thing.
     */
    private List<Expr> flatArgs() {
        boolean any = false;
        for (Expr e : args) {
            if (e.op == Op.POINT) {
                any = true;
                break;
            }
        }
        if (!any) {
            return args;
        }
        List<Expr> flat = new ArrayList<>();
        for (Expr e : args) {
            if (e.op == Op.POINT) {
                flat.addAll(e.args);
            } else {
                flat.add(e);
            }
        }
        return flat;
    }

    /** Linear interpolation between (x,y) pairs; clamped outside the declared range. */
    private double curve(EvalContext ctx) {
        List<Expr> flat = flatArgs();
        if (flat.isEmpty()) {
            return 0;
        }
        double x = flat.get(0).eval(ctx);
        int pairs = (flat.size() - 1) / 2;
        if (pairs == 0) {
            return 0;
        }
        double prevX = flat.get(1).eval(ctx);
        double prevY = flat.get(2).eval(ctx);
        if (x <= prevX) {
            return prevY;
        }
        for (int i = 1; i < pairs; i++) {
            double cx = flat.get(1 + i * 2).eval(ctx);
            double cy = flat.get(2 + i * 2).eval(ctx);
            if (x <= cx) {
                double span = cx - prevX;
                return span == 0 ? cy : prevY + (cy - prevY) * (x - prevX) / span;
            }
            prevX = cx;
            prevY = cy;
        }
        return prevY;
    }

    /** Piecewise constant: y of the greatest threshold x strictly below the input, else 0. */
    private double step(EvalContext ctx) {
        List<Expr> flat = flatArgs();
        if (flat.isEmpty()) {
            return 0;
        }
        double x = flat.get(0).eval(ctx);
        int pairs = (flat.size() - 1) / 2;
        double best = 0;
        double bestX = -Double.MAX_VALUE;
        for (int i = 0; i < pairs; i++) {
            double cx = flat.get(1 + i * 2).eval(ctx);
            double cy = flat.get(2 + i * 2).eval(ctx);
            if (x > cx && cx >= bestX) {
                bestX = cx;
                best = cy;
            }
        }
        return best;
    }

    private double arg(int i, EvalContext ctx) {
        return i < args.size() ? args.get(i).eval(ctx) : 0;
    }

    private static double bool(boolean b) {
        return b ? 1 : 0;
    }

    // ------------------------------------------------------------------ description

    /** Infix rendering used by /carryweight explain so an admin sees the formula that actually ran. */
    public String describe() {
        switch (op) {
            case NUMBER:
                return num(literal);
            case VARIABLE:
                return name;
            case ADD:
                return join(" + ");
            case MUL:
                return join(" * ");
            case SUB:
                return "(" + a(0) + " - " + a(1) + ")";
            case DIV:
                return "(" + a(0) + " / " + a(1) + ")";
            case MOD:
                return "(" + a(0) + " % " + a(1) + ")";
            case POW:
                return "(" + a(0) + " ^ " + a(1) + ")";
            case POINT:
                return "[" + join(", ") + "]";
            case NEG:
                return "-" + a(0);
            case NOT:
                return "!" + a(0);
            case EQ:
                return "(" + a(0) + " == " + a(1) + ")";
            case NEQ:
                return "(" + a(0) + " != " + a(1) + ")";
            case LT:
                return "(" + a(0) + " < " + a(1) + ")";
            case LTE:
                return "(" + a(0) + " <= " + a(1) + ")";
            case GT:
                return "(" + a(0) + " > " + a(1) + ")";
            case GTE:
                return "(" + a(0) + " >= " + a(1) + ")";
            case AND:
                return join(" && ");
            case OR:
                return join(" || ");
            case IF:
                return "if(" + a(0) + ", " + a(1) + ", " + (args.size() > 2 ? a(2) : "0") + ")";
            default:
                return op.name().toLowerCase(Locale.ROOT) + "(" + join(", ") + ")";
        }
    }

    private String a(int i) {
        return i < args.size() ? args.get(i).describe() : "0";
    }

    private String join(String sep) {
        StringBuilder b = new StringBuilder();
        if (op == Op.ADD || op == Op.MUL || op == Op.AND || op == Op.OR) {
            b.append('(');
        }
        for (int i = 0; i < args.size(); i++) {
            if (i > 0) {
                b.append(sep);
            }
            b.append(args.get(i).describe());
        }
        if (op == Op.ADD || op == Op.MUL || op == Op.AND || op == Op.OR) {
            b.append(')');
        }
        return b.toString();
    }

    private static String num(double v) {
        if (v == Math.floor(v) && !Double.isInfinite(v) && Math.abs(v) < 1e15) {
            return String.valueOf((long) v);
        }
        return String.valueOf(v);
    }

    // ------------------------------------------------------------------ parsing

    public static Expr parse(JsonElement e, String path) {
        if (e == null || e.isJsonNull()) {
            throw new ExprException(path, "expression is missing");
        }
        if (e.isJsonPrimitive()) {
            if (e.getAsJsonPrimitive().isBoolean()) {
                return number(e.getAsBoolean() ? 1 : 0);
            }
            if (e.getAsJsonPrimitive().isNumber()) {
                return number(e.getAsDouble());
            }
            try {
                return ExprLang.parse(e.getAsString());
            } catch (ExprException ex) {
                throw new ExprException(path, ex.reason());
            }
        }
        if (e.isJsonArray()) {
            // [a, b, c] is shorthand for a sum, mirroring the "values" form.
            List<Expr> parts = new ArrayList<>();
            JsonArray arr = e.getAsJsonArray();
            for (int i = 0; i < arr.size(); i++) {
                parts.add(parse(arr.get(i), path + "[" + i + "]"));
            }
            return of(Op.ADD, parts);
        }
        JsonObject o = e.getAsJsonObject();
        if (o.has("variable")) {
            Double def = o.has("default") ? o.get("default").getAsDouble() : null;
            return variable(o.get("variable").getAsString(), def);
        }
        if (o.has("value") && !o.has("operation")) {
            return parse(o.get("value"), path + ".value");
        }
        if (!o.has("operation")) {
            throw new ExprException(path, "object needs \"operation\" or \"variable\"");
        }
        String raw = o.get("operation").getAsString();
        Op op = op(raw, path);
        List<Expr> args = new ArrayList<>();
        if (o.has("values")) {
            JsonArray arr = o.getAsJsonArray("values");
            for (int i = 0; i < arr.size(); i++) {
                args.add(parse(arr.get(i), path + ".values[" + i + "]"));
            }
        }
        if (o.has("left")) {
            args.add(parse(o.get("left"), path + ".left"));
        }
        if (o.has("right")) {
            args.add(parse(o.get("right"), path + ".right"));
        }
        if (op == Op.IF) {
            List<Expr> c = new ArrayList<>();
            c.add(parse(o.get("condition"), path + ".condition"));
            c.add(parse(o.get("then"), path + ".then"));
            if (o.has("else")) {
                c.add(parse(o.get("else"), path + ".else"));
            }
            return of(Op.IF, c);
        }
        if (op == Op.CLAMP) {
            return of(Op.CLAMP, parse(o.get("value"), path + ".value"),
                    parse(o.get("min"), path + ".min"), parse(o.get("max"), path + ".max"));
        }
        if (op == Op.PERCENT_OF) {
            return of(Op.PERCENT_OF, parse(o.get("value"), path + ".value"), parse(o.get("of"), path + ".of"));
        }
        if (op == Op.CURVE || op == Op.STEP) {
            List<Expr> c = new ArrayList<>();
            c.add(parse(o.get("input"), path + ".input"));
            JsonArray pts = o.getAsJsonArray("points");
            if (pts == null) {
                throw new ExprException(path, "\"" + raw + "\" needs a \"points\" array");
            }
            for (int i = 0; i < pts.size(); i++) {
                JsonElement p = pts.get(i);
                if (p.isJsonArray()) {
                    JsonArray pa = p.getAsJsonArray();
                    c.add(parse(pa.get(0), path + ".points[" + i + "][0]"));
                    c.add(parse(pa.get(1), path + ".points[" + i + "][1]"));
                } else {
                    JsonObject po = p.getAsJsonObject();
                    String kx = po.has("x") ? "x" : (po.has("at") ? "at" : "from");
                    String ky = po.has("y") ? "y" : "value";
                    c.add(parse(po.get(kx), path + ".points[" + i + "]." + kx));
                    c.add(parse(po.get(ky), path + ".points[" + i + "]." + ky));
                }
            }
            return of(op, c);
        }
        if (o.has("value") && args.isEmpty()) {
            args.add(parse(o.get("value"), path + ".value"));
        }
        if (o.has("input") && args.isEmpty()) {
            args.add(parse(o.get("input"), path + ".input"));
        }
        if (args.isEmpty()) {
            throw new ExprException(path, "\"" + raw + "\" has no operands");
        }
        return of(op, args);
    }

    private static Op op(String raw, String path) {
        switch (raw.toLowerCase(Locale.ROOT)) {
            case "add": case "plus": case "sum": return Op.ADD;
            case "subtract": case "sub": case "minus": return Op.SUB;
            case "multiply": case "mul": case "times": case "product": return Op.MUL;
            case "divide": case "div": return Op.DIV;
            case "modulo": case "mod": case "remainder": return Op.MOD;
            case "power": case "pow": return Op.POW;
            case "negate": case "neg": return Op.NEG;
            case "abs": case "absolute": return Op.ABS;
            case "sqrt": return Op.SQRT;
            case "exp": return Op.EXP;
            case "log": case "ln": return Op.LOG;
            case "log10": return Op.LOG10;
            case "floor": return Op.FLOOR;
            case "ceil": case "ceiling": return Op.CEIL;
            case "round": return Op.ROUND;
            case "trunc": case "truncate": return Op.TRUNC;
            case "sign": case "signum": return Op.SIGN;
            case "min": return Op.MIN;
            case "max": return Op.MAX;
            case "avg": case "average": case "mean": return Op.AVG;
            case "eq": case "equals": return Op.EQ;
            case "neq": case "notequals": return Op.NEQ;
            case "lt": case "less": return Op.LT;
            case "lte": case "lessorequal": return Op.LTE;
            case "gt": case "greater": return Op.GT;
            case "gte": case "greaterorequal": return Op.GTE;
            case "and": case "all": return Op.AND;
            case "or": case "any": return Op.OR;
            case "not": return Op.NOT;
            case "if": case "conditional": return Op.IF;
            case "clamp": return Op.CLAMP;
            case "curve": case "lerp": case "interpolate": return Op.CURVE;
            case "step": case "tiers": case "piecewise": return Op.STEP;
            case "percentof": case "percent": return Op.PERCENT_OF;
            default:
                throw new ExprException(path, "unknown operation \"" + raw + "\". Supported: "
                        + Arrays.toString(Op.values()));
        }
    }

    /** Collects every variable this tree reads, for validation and /carryweight vars. */
    /**
     * Returns a copy with every {@code custom.<name>} reference replaced by the declared formula,
     * so a user-defined variable costs nothing at runtime and works in any context.
     * Cycles are cut: a variable that (transitively) refers to itself resolves to 0.
     */
    public Expr inline(java.util.Map<String, Expr> definitions) {
        return inline(definitions, new java.util.ArrayDeque<>());
    }

    private Expr inline(java.util.Map<String, Expr> definitions, java.util.Deque<String> active) {
        if (op == Op.VARIABLE && name != null && name.startsWith("custom.")) {
            String key = name.substring("custom.".length());
            Expr def = definitions.get(key);
            if (def == null) {
                return this;
            }
            if (active.contains(key)) {
                throw new ExprException("variables." + key,
                        "variable \"" + key + "\" refers to itself (" + String.join(" -> ", active) + ")");
            }
            active.push(key);
            Expr result = def.inline(definitions, active);
            active.pop();
            return result;
        }
        if (args.isEmpty()) {
            return this;
        }
        List<Expr> copy = new ArrayList<>(args.size());
        boolean changed = false;
        for (Expr e : args) {
            Expr r = e.inline(definitions, active);
            changed |= r != e;
            copy.add(r);
        }
        return changed ? new Expr(op, literal, name, fallback, List.copyOf(copy)) : this;
    }

    public void collectVariables(java.util.Set<String> out) {
        if (op == Op.VARIABLE) {
            out.add(name);
        }
        for (Expr e : args) {
            e.collectVariables(out);
        }
    }

    @Override
    public String toString() {
        return describe();
    }
}
