package org.wolfnative.sample;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** A jump (213) to a label (212) inside a branch: when that branch ends, its other cases are skipped, as always. */
public class LabelJumpTest {
    private static final Memory.Ctx CTX = new Memory.Ctx(0, -1, 9);
    private static final int COUNT = 1600012, ONE = 1600020, TWO = 1600021, OTHER = 1600022;
    private final MainActivity a;
    private final JSONArray commands = new JSONArray();

    public LabelJumpTest() throws Exception { a = SaveTest.engine(); }

    private LabelJumpTest add(int depth, int code, String args, String... strings) throws Exception {
        commands.put(new JSONObject().put("code", code).put("depth", depth).put("args", new JSONArray(args)).put("strings", new JSONArray(strings)));
        return this;
    }
    private LabelJumpTest count(int depth, int variable) throws Exception { return add(depth, 121, "[" + variable + ",1,0,256]"); }

    private void run() throws Exception {
        Interpreter in = new Interpreter(a, "Common 9", false, commands, CTX);
        a.runInterpreter(in);
        assertTrue("still running after " + a.frameCommands + " commands: " + a.issues, in.finished());
    }
    private int value(int variable) { return a.memory.get(variable, CTX); }

    /** Name entry: the letter that fills the name is added in the "else" and jumps into the "if" (name is full). */
    @Test public void fromTheElseIntoTheIf() throws Exception {
        add(0, 121, "[" + COUNT + ",4,0,0]");
        add(0, 111, "[17," + COUNT + ",5,2]");
        add(0, 401, "[1]").add(1, 212, "[]", "full").count(1, ONE).add(1, 0, "[]");
        add(0, 420, "[0]").count(1, OTHER).count(1, COUNT);
        add(1, 111, "[1," + COUNT + ",5,2]").add(1, 401, "[1]").add(2, 213, "[]", "full").add(2, 0, "[]").add(1, 499, "[]").add(1, 0, "[]");
        add(0, 499, "[]");
        run();
        assertEquals("letters added", 1, value(OTHER));
        assertEquals(1, value(ONE));
        assertEquals(5, value(COUNT));
    }

    @Test public void fromOneCaseIntoAnEarlierOne() throws Exception {
        add(0, 121, "[" + COUNT + ",2,0,0]");
        add(0, 111, "[2," + COUNT + ",1,2," + COUNT + ",2,2]");
        add(0, 401, "[1]").add(1, 212, "[]", "one").count(1, ONE).add(1, 0, "[]");
        add(0, 401, "[2]").count(1, TWO).add(1, 111, "[1," + TWO + ",1,2]").add(1, 401, "[1]").add(2, 213, "[]", "one").add(1, 499, "[]").add(1, 0, "[]");
        add(0, 499, "[]");
        run();
        assertEquals(1, value(ONE));
        assertEquals(1, value(TWO));
    }

    /** The label is two branches and a loop deep, and the jump comes from outside all of them. */
    @Test public void intoNestedBranches() throws Exception {
        add(0, 111, "[17," + COUNT + ",9,2]").add(0, 401, "[1]");
        add(1, 170, "[]").add(2, 111, "[17," + COUNT + ",9,2]").add(2, 401, "[1]").add(3, 212, "[]", "deep").count(3, ONE).add(3, 171, "[]");
        add(2, 420, "[0]").count(3, TWO).add(3, 171, "[]").add(2, 499, "[]").add(1, 498, "[]").add(1, 0, "[]");
        add(0, 420, "[0]").count(1, OTHER).add(1, 213, "[]", "deep").add(1, 0, "[]").add(0, 499, "[]");
        run();
        assertEquals(1, value(ONE));
        assertEquals(0, value(TWO));
        assertEquals("the outer else once", 1, value(OTHER));
    }

    /** Into the "else": the cases before it are behind, and the command after the branch runs once. */
    @Test public void intoTheElse() throws Exception {
        add(0, 111, "[17," + COUNT + ",0,2]");
        add(0, 401, "[1]").count(1, ONE).add(1, 213, "[]", "else").add(0, 420, "[0]").add(1, 212, "[]", "else").count(1, OTHER).add(1, 0, "[]").add(0, 499, "[]").count(0, TWO);
        run();
        assertEquals(1, value(ONE));
        assertEquals(1, value(OTHER));
        assertEquals(1, value(TWO));
    }

    /** Games ship with jumps to labels that are not in the event (also with an empty name): the event goes on. */
    @Test public void aLabelThatDoesNotExistIsIgnored() throws Exception {
        add(0, 212, "[]", "other").count(0, ONE).add(0, 213, "[]", "").count(0, TWO).add(0, 213, "[]", "missing").count(0, OTHER);
        run();
        assertEquals(1, value(ONE));
        assertEquals(1, value(TWO));
        assertEquals(1, value(OTHER));
        assertEquals("both jumps are in the log: " + a.issues, 2, a.issues.keySet().stream().filter(i -> i.contains("213")).count());
    }

    /** Inside a branch, going on means the rest of that case and not the other cases. */
    @Test public void anIgnoredJumpStaysInItsBranch() throws Exception {
        add(0, 111, "[17," + COUNT + ",0,2]");
        add(0, 401, "[1]").add(1, 213, "[]", "").count(1, ONE).add(1, 0, "[]").add(0, 420, "[0]").count(1, OTHER).add(1, 0, "[]").add(0, 499, "[]").count(0, TWO);
        run();
        assertEquals(1, value(ONE));
        assertEquals(0, value(OTHER));
        assertEquals(1, value(TWO));
    }

    /** An empty name is still a name when the event has such a label. */
    @Test public void anEmptyLabelThatExistsIsFound() throws Exception {
        add(0, 213, "[]", "").count(0, OTHER).add(0, 212, "[]", "").count(0, ONE);
        run();
        assertEquals(0, value(OTHER));
        assertEquals(1, value(ONE));
    }
}
