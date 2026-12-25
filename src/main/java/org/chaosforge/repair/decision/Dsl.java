package org.chaosforge.repair.decision;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 确定性条件 DSL：字段 + 比较算子（== != &gt; &gt;= &lt; &lt;= in contains）+ AND/OR + 括号。
 * 递归下降解析；类型不匹配显式报错，变量缺失返回 UNKNOWN，不静默当假。
 */
public final class Dsl {

    public enum Outcome { TRUE, FALSE, UNKNOWN }

    public record Eval(Outcome outcome, Object value, String detail) {
        public static Eval bool(boolean b, String detail) {
            return new Eval(b ? Outcome.TRUE : Outcome.FALSE, b, detail);
        }

        public static Eval unknown(String detail) {
            return new Eval(Outcome.UNKNOWN, null, detail);
        }
    }

    public interface Expr {
        Eval eval(Map<String, Object> vars);
    }

    public record Literal(Object value) implements Expr {
        public Eval eval(Map<String, Object> vars) {
            return new Eval(Outcome.TRUE, value, "字面量 " + value);
        }

        public String toString() {
            return String.valueOf(value);
        }
    }

    public record Var(String name) implements Expr {
        public Eval eval(Map<String, Object> vars) {
            if (!vars.containsKey(name) || vars.get(name) == null) {
                return Eval.unknown("变量缺失：" + name);
            }
            Object v = vars.get(name);
            return new Eval(Outcome.TRUE, v, name + "=" + v);
        }

        public String toString() {
            return name;
        }
    }

    public record ListExpr(List<Expr> items) implements Expr {
        public Eval eval(Map<String, Object> vars) {
            List<Object> out = new ArrayList<>();
            for (Expr item : items) {
                Eval e = item.eval(vars);
                if (e.outcome() == Outcome.UNKNOWN) {
                    return Eval.unknown(e.detail());
                }
                out.add(e.value());
            }
            return new Eval(Outcome.TRUE, out, out.toString());
        }

        public String toString() {
            return items.toString();
        }
    }

    public record Binary(String op, Expr left, Expr right, int column) implements Expr {
        public Eval eval(Map<String, Object> vars) {
            Eval l = left.eval(vars);
            if ("AND".equals(op) && l.outcome() == Outcome.FALSE) {
                return Eval.bool(false, "AND 左支为假：" + l.detail());
            }
            if ("OR".equals(op) && l.outcome() == Outcome.TRUE) {
                return Eval.bool(true, "OR 左支为真：" + l.detail());
            }
            Eval r = right.eval(vars);
            if ("AND".equals(op)) {
                if (r.outcome() == Outcome.FALSE) {
                    return Eval.bool(false, "AND 右支为假：" + r.detail());
                }
                if (l.outcome() == Outcome.UNKNOWN || r.outcome() == Outcome.UNKNOWN) {
                    return Eval.unknown("AND 存在不可判定支：" + l.detail() + " / " + r.detail());
                }
                return Eval.bool(true, l.detail() + " AND " + r.detail());
            }
            if ("OR".equals(op)) {
                if (l.outcome() == Outcome.TRUE || r.outcome() == Outcome.TRUE) {
                    return Eval.bool(true, l.detail() + " OR " + r.detail());
                }
                if (l.outcome() == Outcome.UNKNOWN || r.outcome() == Outcome.UNKNOWN) {
                    return Eval.unknown("OR 存在不可判定支：" + l.detail() + " / " + r.detail());
                }
                return Eval.bool(false, l.detail() + " OR " + r.detail());
            }
            if (l.outcome() == Outcome.UNKNOWN || r.outcome() == Outcome.UNKNOWN) {
                return Eval.unknown("比较项缺失：" + l.detail() + " / " + r.detail());
            }
            boolean result = compare(op, l.value(), r.value());
            return Eval.bool(result, l.detail() + " " + op + " " + r.detail() + " → " + result);
        }

        public String toString() {
            return "(" + left + " " + op + " " + right + ")";
        }

        @SuppressWarnings("unchecked")
        private boolean compare(String operator, Object a, Object b) {
            if ("in".equals(operator)) {
                if (!(b instanceof List<?> list)) {
                    throw typeError(operator, a, b);
                }
                for (Object item : list) {
                    if (!sameType(a, item)) {
                        throw typeError(operator, a, item);
                    }
                    if (a.equals(item)) {
                        return true;
                    }
                }
                return false;
            }
            if ("contains".equals(operator)) {
                if (a instanceof String sa && b instanceof String sb) {
                    return sa.contains(sb);
                }
                if (a instanceof List<?> list) {
                    for (Object item : list) {
                        if (!sameType(item, b)) {
                            throw typeError(operator, item, b);
                        }
                        if (item.equals(b)) {
                            return true;
                        }
                    }
                    return false;
                }
                throw typeError(operator, a, b);
            }
            if ("==".equals(operator)) {
                return a.equals(b);
            }
            if ("!=".equals(operator)) {
                return !a.equals(b);
            }
            if (!sameType(a, b)) {
                throw typeError(operator, a, b);
            }
            int cmp;
            if (a instanceof Number na && b instanceof Number nb) {
                cmp = Double.compare(na.doubleValue(), nb.doubleValue());
            } else if (a instanceof String sa && b instanceof String sb) {
                cmp = sa.compareTo(sb);
            } else {
                throw typeError(operator, a, b);
            }
            return switch (operator) {
                case ">" -> cmp > 0;
                case ">=" -> cmp >= 0;
                case "<" -> cmp < 0;
                case "<=" -> cmp <= 0;
                default -> throw new DslException("列 " + column + "：未知比较算子 " + operator);
            };
        }

        private boolean sameType(Object a, Object b) {
            if (a == null || b == null) {
                return a == b;
            }
            return (a instanceof Number && b instanceof Number) || a.getClass().equals(b.getClass());
        }

        private DslTypeException typeError(String operator, Object a, Object b) {
            String at = a == null ? "null" : a.getClass().getSimpleName();
            String bt = b == null ? "null" : b.getClass().getSimpleName();
            return new DslTypeException("列 " + column + "：算子 " + operator + " 类型不匹配（" + at + " 与 " + bt
                    + "），规则标记为不可用，不静默当假");
        }
    }

    private final List<Token> tokens;
    private int pos;

    private Dsl(String text) {
        this.tokens = lex(text);
    }

    public static Expr parse(String text) {
        Dsl dsl = new Dsl(text);
        Expr expr = dsl.parseOr();
        if (dsl.peek().type() != Tok.EOF) {
            throw new DslException("列 " + dsl.peek().col() + "：表达式结尾存在多余内容 " + dsl.peek().text());
        }
        return expr;
    }

    public static Eval evaluate(String expression, Map<String, Object> vars) {
        return parse(expression).eval(vars);
    }

    private Expr parseOr() {
        Expr left = parseAnd();
        while (peekWord("OR")) {
            int col = advance().col();
            left = new Binary("OR", left, parseAnd(), col);
        }
        return left;
    }

    private Expr parseAnd() {
        Expr left = parseCompare();
        while (peekWord("AND")) {
            int col = advance().col();
            left = new Binary("AND", left, parseCompare(), col);
        }
        return left;
    }

    private Expr parseCompare() {
        Expr left = parsePrimary();
        Token op = peek();
        if (op.type() == Tok.OP || peekWord("IN") || peekWord("CONTAINS")) {
            advance();
            String name = op.type() == Tok.OP ? op.text() : op.text().toLowerCase();
            return new Binary(name, left, parsePrimary(), op.col());
        }
        return left;
    }

    private Expr parsePrimary() {
        Token t = advance();
        return switch (t.type()) {
            case LPAREN -> {
                Expr inner = parseOr();
                expect(Tok.RPAREN, "缺少右括号");
                yield inner;
            }
            case STRING -> new Literal(t.value());
            case NUMBER -> new Literal(t.value());
            case IDENT -> {
                if ("true".equalsIgnoreCase(t.text())) {
                    yield new Literal(Boolean.TRUE);
                }
                if ("false".equalsIgnoreCase(t.text())) {
                    yield new Literal(Boolean.FALSE);
                }
                if ("null".equalsIgnoreCase(t.text())) {
                    yield new Literal(null);
                }
                yield new Var(t.text());
            }
            case LBRACKET -> {
                List<Expr> items = new ArrayList<>();
                if (peek().type() != Tok.RBRACKET) {
                    while (true) {
                        items.add(parsePrimary());
                        if (peek().type() == Tok.COMMA) {
                            advance();
                            continue;
                        }
                        break;
                    }
                }
                expect(Tok.RBRACKET, "缺少 ]");
                yield new ListExpr(items);
            }
            default -> throw new DslException("列 " + t.col() + "：期望表达式片段，实际为 " + t.text());
        };
    }

    private Token peek() {
        return tokens.get(pos);
    }

    private boolean peekWord(String word) {
        Token t = peek();
        return t.type() == Tok.IDENT && word.equalsIgnoreCase(t.text());
    }

    private Token advance() {
        return tokens.get(pos++);
    }

    private void expect(Tok type, String msg) {
        Token t = advance();
        if (t.type() != type) {
            throw new DslException("列 " + t.col() + "：" + msg);
        }
    }

    private static List<Token> lex(String text) {
        List<Token> out = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            int col = i + 1;
            if (c == '\'' || c == '"') {
                int end = ++i;
                StringBuilder sb = new StringBuilder();
                while (i < text.length() && text.charAt(i) != c) {
                    sb.append(text.charAt(i++));
                }
                if (i >= text.length()) {
                    throw new DslException("列 " + col + "：字符串未闭合");
                }
                i++;
                out.add(new Token(Tok.STRING, sb.toString(), col, sb.toString()));
                continue;
            }
            if (c == '(' || c == ')' || c == '[' || c == ']' || c == ',') {
                Tok type = switch (c) {
                    case '(' -> Tok.LPAREN;
                    case ')' -> Tok.RPAREN;
                    case '[' -> Tok.LBRACKET;
                    case ']' -> Tok.RBRACKET;
                    default -> Tok.COMMA;
                };
                out.add(new Token(type, String.valueOf(c), col, c));
                i++;
                continue;
            }
            if ("=!<>".indexOf(c) >= 0) {
                String op = String.valueOf(c);
                if (i + 1 < text.length() && text.charAt(i + 1) == '=') {
                    op += "=";
                    i++;
                }
                out.add(new Token(Tok.OP, op, col, op));
                i++;
                continue;
            }
            if (Character.isDigit(c)) {
                int start = i;
                while (i < text.length() && (Character.isDigit(text.charAt(i)) || text.charAt(i) == '.')) {
                    i++;
                }
                String s = text.substring(start, i);
                out.add(new Token(Tok.NUMBER, s, col, Double.parseDouble(s)));
                continue;
            }
            if (Character.isLetter(c) || c == '_') {
                int start = i;
                while (i < text.length() && (Character.isLetterOrDigit(text.charAt(i)) || "_.".indexOf(text.charAt(i)) >= 0)) {
                    i++;
                }
                String s = text.substring(start, i);
                out.add(new Token(Tok.IDENT, s, col, s));
                continue;
            }
            throw new DslException("列 " + col + "：非法字符 " + c);
        }
        out.add(new Token(Tok.EOF, "", text.length() + 1, null));
        return out;
    }

    private enum Tok { IDENT, STRING, NUMBER, OP, LPAREN, RPAREN, LBRACKET, RBRACKET, COMMA, EOF }

    private record Token(Tok type, String text, int col, Object value) {
    }

    public static class DslException extends RuntimeException {
        public DslException(String message) {
            super(message);
        }
    }

    public static final class DslTypeException extends DslException {
        public DslTypeException(String message) {
            super(message);
        }
    }
}
