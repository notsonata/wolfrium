package org.wolfnative.sample;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * Regular expressions for plugins (untrusted patterns). Android's java.util.regex runs in native code: a pattern that
 * backtracks for minutes, such as (a+)+$, can be neither limited nor interrupted there. This backtracking matcher counts
 * its steps and gives up at a limit.
 *
 * Syntax: literals, . [classes] \d \w \s \b (Unicode) \D \W \S \B, \p{L N P S Z Lu Ll IsHiragana...}, ^ $ \A \z \Z,
 * (groups) (?:...) (?&lt;name&gt;...) lookahead and lookbehind, |, * + ? {n,m} and their lazy forms, \1..\9,
 * \n \r \t \f, \x41, \u3042, and (?i) (?s) (?m) at the start. Anything else is a syntax error.
 * Replacement: $1..$99, ${name}, $$ for a dollar sign. A backslash is an ordinary character there, because WOLF's text
 * codes start with one ("\ax[20]").
 */
final class SafeRegex {
    static final class SyntaxException extends Exception { SyntaxException(String m) { super(m); } }
    /** The step or output limit was reached. */
    static final class LimitException extends Exception { LimitException() { super(null, null, false, false); } }

    private static final int MAX_PATTERN = 2000, MAX_CODE = 20000, MAX_REPEAT = 1000, MAX_DEPTH = 60;
    private static final int CHAR = 0, SET = 1, SPLIT = 2, JUMP = 3, SAVE = 4, CHECK = 5, BACKREF = 6, LOOK = 7, ASSERT = 8, MATCH = 9;
    private static final int LINE_START = 0, LINE_END = 1, INPUT_START = 2, INPUT_END = 3, FINAL_END = 4, WORD = 5, NOT_WORD = 6;
    private static final int AHEAD = 0, NOT_AHEAD = 1, BEHIND = 2, NOT_BEHIND = 3;

    private static final class Instruction {
        final int op;
        int x, y;
        Set set;
        Instruction(int op, int x, int y) { this.op = op; this.x = x; this.y = y; }
    }

    private static final class Set {
        final List<IntPredicate> any = new ArrayList<>();
        boolean negated;
        boolean has(int c, boolean fold) {
            boolean in = test(c) || fold && (test(Character.toLowerCase(c)) || test(Character.toUpperCase(c)));
            return in != negated;
        }
        private boolean test(int c) { for (IntPredicate p : any) if (p.test(c)) return true; return false; }
    }

    // ---------------------------------------------------------------- syntax tree

    private static final int N_CHAR = 0, N_SET = 1, N_SEQUENCE = 2, N_EITHER = 3, N_REPEAT = 4, N_GROUP = 5, N_LOOK = 6, N_ASSERT = 7, N_BACKREF = 8;
    private static final class Node {
        final int type;
        int value, min, max;
        boolean lazy;
        Set set;
        final List<Node> kids = new ArrayList<>();
        Node(int type, int value) { this.type = type; this.value = value; }
    }

    private final String pattern;
    private int at, depth, groups = 1, loops, work;
    private boolean fold, dotAll, multiline;
    private final HashMap<String, Integer> names = new HashMap<>();
    private final List<Instruction> building = new ArrayList<>();
    private final Instruction[] code;
    private final int slots;
    /** Character every match starts with, or -1. */
    private final int first;
    /** Replacement parts: text at even places, group numbers (Integer) between. */
    private final List<Object> replacement = new ArrayList<>();

    static SafeRegex compile(String pattern, String replacement) throws SyntaxException {
        if (pattern.isEmpty() || pattern.length() > MAX_PATTERN || replacement.length() > MAX_PATTERN) throw new SyntaxException("length");
        return new SafeRegex(pattern, replacement);
    }

    private SafeRegex(String pattern, String replacement) throws SyntaxException {
        this.pattern = pattern;
        while (pattern.startsWith("(?", at) && at + 2 < pattern.length() && "ism".indexOf(pattern.charAt(at + 2)) >= 0) {
            for (at += 2; at < pattern.length() && pattern.charAt(at) != ')'; at++) switch (pattern.charAt(at)) {
                case 'i': fold = true; break;
                case 's': dotAll = true; break;
                case 'm': multiline = true; break;
                default: throw error("flag");
            }
            if (at++ >= pattern.length()) throw error("flag");
        }
        Node tree = alternatives();
        if (at < pattern.length()) throw error("unmatched )");
        emit(tree);
        add(MATCH, 0, 0);
        code = building.toArray(new Instruction[0]);
        slots = groups * 2 + loops;
        // Loop marks are numbered from 0 while the number of groups is still unknown.
        for (Instruction i : code) if (i.op == CHECK || i.op == SAVE && i.y == 1) i.x += groups * 2;
        for (Instruction i : code) if (i.op == BACKREF && i.x >= groups) throw error("group");
        int start = 0;
        while (code[start].op == SAVE) start++;
        first = !fold && code[start].op == CHAR && code[start].x < 0x10000 ? code[start].x : -1;
        parseReplacement(replacement);
    }

    private SyntaxException error(String what) { return new SyntaxException(what + " @" + at); }
    private boolean more() { return at < pattern.length(); }
    private boolean eat(char c) { if (more() && pattern.charAt(at) == c) { at++; return true; } return false; }
    private int next() throws SyntaxException {
        if (!more()) throw error("end");
        int c = pattern.codePointAt(at);
        at += Character.charCount(c);
        return c;
    }

    private Node alternatives() throws SyntaxException {
        if (++depth > MAX_DEPTH) throw error("depth");
        Node either = new Node(N_EITHER, 0);
        do either.kids.add(sequence()); while (eat('|'));
        depth--;
        return either.kids.size() == 1 ? either.kids.get(0) : either;
    }

    private Node sequence() throws SyntaxException {
        Node seq = new Node(N_SEQUENCE, 0);
        while (more() && pattern.charAt(at) != '|' && pattern.charAt(at) != ')') {
            Node atom = atom();
            int min, max;
            if (eat('*')) { min = 0; max = -1; }
            else if (eat('+')) { min = 1; max = -1; }
            else if (eat('?')) { min = 0; max = 1; }
            else {
                java.util.regex.Matcher m = BOUNDS.matcher(pattern).region(at, pattern.length());
                if (!m.lookingAt()) { seq.kids.add(atom); continue; }
                at = m.end();
                min = Integer.parseInt(m.group(1));
                max = m.group(2) == null ? min : m.group(3).isEmpty() ? -1 : Integer.parseInt(m.group(3));
                if (min > MAX_REPEAT || max > MAX_REPEAT || max >= 0 && max < min) throw error("repeat");
            }
            if (atom.type == N_ASSERT || atom.type == N_LOOK) throw error("repeat");
            Node repeat = new Node(N_REPEAT, 0);
            repeat.min = min; repeat.max = max; repeat.lazy = eat('?');
            if (more() && "*+?".indexOf(pattern.charAt(at)) >= 0) throw error("repeat");
            repeat.kids.add(atom);
            seq.kids.add(repeat);
        }
        return seq;
    }
    private static final java.util.regex.Pattern BOUNDS = java.util.regex.Pattern.compile("\\{(\\d{1,5})(,(\\d{0,5}))?\\}");

    private Node atom() throws SyntaxException {
        int c = next();
        switch (c) {
            case '(': {
                Node n;
                if (!eat('?')) n = new Node(N_GROUP, groups++);
                else if (eat(':')) n = new Node(N_SEQUENCE, 0);
                else if (eat('=')) n = new Node(N_LOOK, AHEAD);
                else if (eat('!')) n = new Node(N_LOOK, NOT_AHEAD);
                else if (eat('<')) {
                    if (eat('=')) n = new Node(N_LOOK, BEHIND);
                    else if (eat('!')) n = new Node(N_LOOK, NOT_BEHIND);
                    else {
                        int end = pattern.indexOf('>', at);
                        String name = end < 0 ? "" : pattern.substring(at, end);
                        if (!name.matches("[A-Za-z][A-Za-z0-9]*") || names.put(name, groups) != null) throw error("name");
                        at = end + 1;
                        n = new Node(N_GROUP, groups++);
                    }
                } else throw error("(?");
                n.kids.add(alternatives());
                if (!eat(')')) throw error("missing )");
                return n;
            }
            case '[': return set(charClass());
            case '.': {
                Set s = new Set();
                if (dotAll) s.any.add(x -> true);
                else s.any.add(x -> x != '\n' && x != '\r' && x != 0x85 && x != 0x2028 && x != 0x2029);
                return set(s);
            }
            case '^': return new Node(N_ASSERT, multiline ? LINE_START : INPUT_START);
            case '$': return new Node(N_ASSERT, multiline ? LINE_END : FINAL_END);
            case '*': case '+': case '?': throw error("repeat");
            case '\\': {
                int e = next();
                switch (e) {
                    case 'b': return new Node(N_ASSERT, WORD);
                    case 'B': return new Node(N_ASSERT, NOT_WORD);
                    case 'A': return new Node(N_ASSERT, INPUT_START);
                    case 'z': return new Node(N_ASSERT, INPUT_END);
                    case 'Z': return new Node(N_ASSERT, FINAL_END);
                }
                if (e >= '1' && e <= '9') return new Node(N_BACKREF, e - '0');
                IntPredicate type = type(e);
                if (type == null) return new Node(N_CHAR, escaped(e));
                Set s = new Set();
                s.any.add(type);
                return set(s);
            }
            default: return new Node(N_CHAR, c);
        }
    }

    private static Node set(Set s) { Node n = new Node(N_SET, 0); n.set = s; return n; }

    private static boolean word(int c) { return Character.isLetterOrDigit(c) || c == '_'; }
    private static boolean space(int c) { return Character.isWhitespace(c) || Character.isSpaceChar(c); }

    /** \d \w \s \p{...} and their negations; null for another escape. */
    private IntPredicate type(int e) throws SyntaxException {
        switch (e) {
            case 'd': return Character::isDigit;
            case 'D': return c -> !Character.isDigit(c);
            case 'w': return SafeRegex::word;
            case 'W': return c -> !word(c);
            case 's': return SafeRegex::space;
            case 'S': return c -> !space(c);
            case 'p': case 'P': {
                int end = pattern.indexOf('}', at);
                if (!eat('{') || end < 0) throw error("\\p");
                String name = pattern.substring(at, end);
                at = end + 1;
                IntPredicate p;
                if (name.startsWith("Is") && name.length() > 2) {
                    Character.UnicodeScript script;
                    try { script = Character.UnicodeScript.forName(name.substring(2)); } catch (IllegalArgumentException x) { throw error("\\p"); }
                    p = c -> Character.UnicodeScript.of(c) == script;
                } else {
                    int mask = 0;
                    switch (name) {
                        case "L": mask = 1 << Character.UPPERCASE_LETTER | 1 << Character.LOWERCASE_LETTER | 1 << Character.TITLECASE_LETTER | 1 << Character.MODIFIER_LETTER | 1 << Character.OTHER_LETTER; break;
                        case "Lu": mask = 1 << Character.UPPERCASE_LETTER; break;
                        case "Ll": mask = 1 << Character.LOWERCASE_LETTER; break;
                        case "N": mask = 1 << Character.DECIMAL_DIGIT_NUMBER | 1 << Character.LETTER_NUMBER | 1 << Character.OTHER_NUMBER; break;
                        case "P": mask = 1 << Character.CONNECTOR_PUNCTUATION | 1 << Character.DASH_PUNCTUATION | 1 << Character.START_PUNCTUATION | 1 << Character.END_PUNCTUATION
                            | 1 << Character.INITIAL_QUOTE_PUNCTUATION | 1 << Character.FINAL_QUOTE_PUNCTUATION | 1 << Character.OTHER_PUNCTUATION; break;
                        case "S": mask = 1 << Character.MATH_SYMBOL | 1 << Character.CURRENCY_SYMBOL | 1 << Character.MODIFIER_SYMBOL | 1 << Character.OTHER_SYMBOL; break;
                        case "Z": mask = 1 << Character.SPACE_SEPARATOR | 1 << Character.LINE_SEPARATOR | 1 << Character.PARAGRAPH_SEPARATOR; break;
                        default: throw error("\\p");
                    }
                    int types = mask;
                    p = c -> (types >> Character.getType(c) & 1) != 0;
                }
                return e == 'p' ? p : p.negate();
            }
            default: return null;
        }
    }

    private int escaped(int e) throws SyntaxException {
        switch (e) {
            case 'n': return '\n';
            case 'r': return '\r';
            case 't': return '\t';
            case 'f': return '\f';
            case 'x': return hex(2);
            case 'u': return hex(4);
        }
        if (e < 128 && Character.isLetterOrDigit(e)) throw error("escape");
        return e;
    }
    private int hex(int digits) throws SyntaxException {
        String s = pattern.substring(at, Math.min(pattern.length(), at + digits));
        if (!s.matches("[0-9A-Fa-f]{" + digits + "}")) throw error("escape");
        at += digits;
        return Integer.parseInt(s, 16);
    }

    private Set charClass() throws SyntaxException {
        Set s = new Set();
        s.negated = eat('^');
        boolean start = true;
        for (;; start = false) {
            int from = next();
            if (from == ']' && !start) return s;
            if (from == '&' && more() && pattern.charAt(at) == '&') throw error("&&");
            if (from == '\\') {
                int e = next();
                IntPredicate type = type(e);
                if (type != null) { s.any.add(type); continue; }
                from = escaped(e);
            }
            int to = from;
            if (at + 1 < pattern.length() && pattern.charAt(at) == '-' && pattern.charAt(at + 1) != ']') {
                at++;
                to = next();
                if (to == '\\') to = escaped(next());
                if (to < from) throw error("range");
            }
            int low = from, high = to;
            s.any.add(c -> c >= low && c <= high);
        }
    }

    private Instruction add(int op, int x, int y) throws SyntaxException {
        if (building.size() >= MAX_CODE) throw error("size");
        Instruction i = new Instruction(op, x, y);
        building.add(i);
        return i;
    }

    private void emit(Node n) throws SyntaxException {
        if (++work > MAX_CODE) throw error("size"); // repeated empty groups add no code
        switch (n.type) {
            case N_CHAR: add(CHAR, fold ? folded(n.value) : n.value, 0); break;
            case N_SET: add(SET, 0, 0).set = n.set; break;
            case N_SEQUENCE: for (Node k : n.kids) emit(k); break;
            case N_EITHER: {
                List<Instruction> ends = new ArrayList<>();
                for (int i = 0; i < n.kids.size(); i++) {
                    boolean last = i == n.kids.size() - 1;
                    Instruction split = last ? null : add(SPLIT, building.size() + 1, 0);
                    emit(n.kids.get(i));
                    if (!last) { ends.add(add(JUMP, 0, 0)); split.y = building.size(); }
                }
                for (Instruction e : ends) e.x = building.size();
                break;
            }
            case N_REPEAT: {
                Node kid = n.kids.get(0);
                for (int i = 0; i < n.min; i++) emit(kid);
                List<Instruction> exits = new ArrayList<>();
                if (n.max < 0) {
                    int top = building.size(), mark = loops++;
                    exits.add(add(SPLIT, top + 1, 0));
                    add(SAVE, mark, 1);
                    emit(kid);
                    add(CHECK, mark, 0); // a turn that matched nothing would repeat for ever
                    add(JUMP, top, 0);
                } else for (int i = n.min; i < n.max; i++) { exits.add(add(SPLIT, building.size() + 1, 0)); emit(kid); }
                for (Instruction e : exits) { e.y = building.size(); if (n.lazy) { e.y = e.x; e.x = building.size(); } }
                break;
            }
            case N_GROUP:
                add(SAVE, n.value * 2, 0); emit(n.kids.get(0)); add(SAVE, n.value * 2 + 1, 0); break;
            case N_LOOK: {
                Instruction look = add(LOOK, n.value, 0);
                emit(n.kids.get(0));
                add(MATCH, 0, 0);
                look.y = building.size();
                break;
            }
            case N_ASSERT: add(ASSERT, n.value, 0); break;
            default: add(BACKREF, n.value, 0);
        }
    }

    private void parseReplacement(String r) throws SyntaxException {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < r.length(); i++) {
            char c = r.charAt(i), d = c == '$' && i + 1 < r.length() ? r.charAt(i + 1) : 0;
            int group;
            if (d == '$') { text.append('$'); i++; continue; }
            else if (d >= '0' && d <= '9') {
                group = d - '0'; i++;
                if (group >= groups) throw new SyntaxException("$" + group);
                if (i + 1 < r.length() && r.charAt(i + 1) >= '0' && r.charAt(i + 1) <= '9' && group * 10 + r.charAt(i + 1) - '0' < groups) group = group * 10 + r.charAt(++i) - '0';
            } else if (d == '{') {
                int end = r.indexOf('}', i);
                Integer named = end < 0 ? null : names.get(r.substring(i + 2, end));
                if (named == null) throw new SyntaxException("${");
                group = named; i = end;
            } else { text.append(c); continue; }
            replacement.add(text.toString()); replacement.add(group);
            text.setLength(0);
        }
        replacement.add(text.toString());
    }

    // ---------------------------------------------------------------- matching

    private String in;
    private int[] regs;
    /** Undone on failure: {instruction, position} to continue from, or {~register, old value}. */
    private int[] back = new int[256];
    private int top, steps;

    /** Steps the last replaceAll used. */
    int used;

    /** Not thread-safe. Throws when it needs more than `limit` steps or the result is longer than maxOutput. */
    String replaceAll(String input, int limit, int maxOutput) throws LimitException {
        in = input;
        regs = new int[slots];
        steps = limit;
        StringBuilder out = null;
        int copied = 0, from = 0;
        try {
            while (from <= input.length()) {
                int start = from, end = -1;
                for (; start <= input.length(); start += start < input.length() ? Character.charCount(input.codePointAt(start)) : 1) {
                    if (first >= 0) { start = input.indexOf(first, start); if (start < 0) break; }
                    Arrays.fill(regs, -1);
                    steps -= slots / 16;
                    top = 0;
                    end = run(0, start, -1);
                    if (end >= 0) break;
                }
                if (end < 0) break;
                if (out == null) out = new StringBuilder();
                out.append(input, copied, start);
                copied = end;
                regs[0] = start; regs[1] = end;
                for (int i = 0; i < replacement.size(); i++) {
                    if (i % 2 == 0) out.append((String) replacement.get(i));
                    else { int g = (Integer) replacement.get(i) * 2; if (regs[g] >= 0 && regs[g + 1] >= regs[g]) out.append(input, regs[g], regs[g + 1]); }
                    if (out.length() > maxOutput) throw new LimitException();
                }
                from = end > start ? end : start < input.length() ? start + Character.charCount(input.codePointAt(start)) : start + 1;
            }
            if (out == null) return input;
            out.append(input, copied, input.length());
            if (out.length() > maxOutput) throw new LimitException();
            return out.toString();
        } finally { used = limit - Math.max(0, steps); in = null; }
    }

    private void push(int a, int b) {
        if (top + 2 > back.length) back = Arrays.copyOf(back, back.length * 2);
        back[top++] = a; back[top++] = b;
    }

    /** Runs from instruction pc at pos; the end of the match (which must be `target` unless -1), or -1. */
    private int run(int pc, int pos, int target) throws LimitException {
        int base = top, length = in.length();
        for (;;) {
            if (--steps < 0) throw new LimitException();
            Instruction i = code[pc];
            boolean ok = true;
            switch (i.op) {
                case CHAR: case SET: {
                    if (pos >= length) { ok = false; break; }
                    int c = in.codePointAt(pos);
                    if (i.op == SET) steps -= i.set.any.size() / 8;
                    ok = i.op == SET ? i.set.has(c, fold) : (fold ? folded(c) : c) == i.x;
                    pos += Character.charCount(c); pc++;
                    break;
                }
                case SPLIT: push(i.y, pos); pc = i.x; break;
                case JUMP: pc = i.x; break;
                case SAVE: push(~i.x, regs[i.x]); regs[i.x] = pos; pc++; break;
                case CHECK: ok = regs[i.x] != pos; pc++; break;
                case BACKREF: {
                    int s = regs[i.x * 2], n = regs[i.x * 2 + 1] - s;
                    ok = s >= 0 && n >= 0 && in.regionMatches(fold, pos, in, s, n);
                    steps -= n > 0 ? n / 8 : 0;
                    pos += Math.max(0, n); pc++;
                    break;
                }
                case ASSERT: ok = holds(i.x, pos); pc++; break;
                case LOOK: {
                    int[] before = regs.clone();
                    steps -= slots / 8;
                    int found = -1;
                    if (i.x == AHEAD || i.x == NOT_AHEAD) found = run(pc + 1, pos, -1);
                    else for (int s = pos; s >= 0 && found < 0; s--) found = run(pc + 1, s, pos);
                    if (i.x == NOT_AHEAD || i.x == NOT_BEHIND) { regs = before; ok = found < 0; }
                    else { ok = found >= 0; for (int r = 0; r < slots; r++) if (regs[r] != before[r]) push(~r, before[r]); }
                    pc = i.y;
                    break;
                }
                default: // MATCH
                    if (target < 0 || pos == target) { top = base; return pos; }
                    ok = false;
            }
            if (ok) continue;
            for (;;) {
                if (top == base) return -1;
                int value = back[--top], where = back[--top];
                if (where >= 0) { pc = where; pos = value; break; }
                regs[~where] = value;
            }
        }
    }

    private boolean holds(int what, int pos) {
        int length = in.length();
        char before = pos > 0 ? in.charAt(pos - 1) : 0, here = pos < length ? in.charAt(pos) : 0;
        switch (what) {
            case INPUT_START: return pos == 0;
            case INPUT_END: return pos == length;
            case FINAL_END: return pos == length || pos == length - 1 && (here == '\n' && before != '\r' || here == '\r') || pos == length - 2 && here == '\r' && in.charAt(pos + 1) == '\n';
            case LINE_START: return pos == 0 || before == '\n' || before == '\r' && here != '\n';
            case LINE_END: return pos == length || here == '\r' || here == '\n' && before != '\r';
            default: return (pos > 0 && word(in.codePointBefore(pos)) != (pos < length && word(in.codePointAt(pos))) || pos == 0 && pos < length && word(in.codePointAt(pos))) == (what == WORD);
        }
    }

    private static int folded(int c) { return Character.toLowerCase(Character.toUpperCase(c)); }
}
