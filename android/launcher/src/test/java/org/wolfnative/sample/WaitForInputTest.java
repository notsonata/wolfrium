package org.wolfnative.sample;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * An event that waits for input takes one press once. Game.exe reads the keys for a waiting 123 from the frame after the
 * one it is reached in, so what one wait took never answers the next (3.739 0xA19FE0, as documented by CrySirror).
 */
public class WaitForInputTest {
    private static final Memory.Ctx CTX = new Memory.Ctx(0, -1, 9);
    private final MainActivity a;
    private Interpreter in;

    public WaitForInputTest() throws Exception { a = SaveTest.engine(); }

    private static JSONObject command(int code, int depth, String args, String... strings) throws Exception {
        return new JSONObject().put("code", code).put("depth", depth).put("args", new JSONArray(args)).put("strings", new JSONArray(strings));
    }

    /** loop { wait for input; text += "K" } */
    private void loop(int flags) throws Exception {
        in = new Interpreter(a, "Common 9 name", false, new JSONArray().put(command(170, 0, "[]"))
            .put(command(123, 1, "[1600000," + flags + "]")).put(command(122, 1, "[1600005,256]", "K")).put(command(498, 0, "[]")), CTX);
    }

    private String frame() throws Exception {
        a.input.frame(++a.frameCount);
        a.frameCommands = 0;
        if (in.waitFrames > 0) in.waitFrames--;
        a.runInterpreter(in);
        String text = a.memory.getS(1600005, CTX);
        return text.length() > 20 ? text.length() + " characters" : text;
    }

    @Test public void aLetterIsTakenOnce() throws Exception {
        loop(0x180); // any key of the keyboard, waiting
        assertEquals("", frame());
        a.input.keysHeld.add(137); a.input.keysTapped.add(137);
        assertEquals("K", frame());
        assertEquals("still held", "K", frame());
        assertEquals("K", frame());
        a.input.keysHeld.remove(137);
        assertEquals("K", frame());
        a.input.keysTapped.add(137);
        assertEquals("a second press", "KK", frame());
    }

    @Test public void aClickIsTakenOncePerFrame() throws Exception {
        loop(0x10390); // left click, waiting
        assertEquals("", frame());
        a.input.mousePress(0); a.input.mouseRelease(0);
        assertEquals("K", frame());
        assertEquals("K", frame());
    }

    @Test public void confirmIsTakenOnce() throws Exception {
        loop(0x90);
        a.input.press(Input.OK);
        assertEquals("K", frame());
        assertEquals("K", frame());
    }

    @Test public void theNextWaitNeedsItsOwnPress() throws Exception {
        in = new Interpreter(a, "Common 9 two", false, new JSONArray().put(command(123, 0, "[1600000,384]")).put(command(123, 0, "[1600001,384]")), CTX);
        a.input.keysTapped.add(137);
        frame();
        frame();
        assertFalse("one press went through both waits", in.finished());
        a.input.keysTapped.add(138);
        frame();
        assertTrue(in.finished());
        assertEquals(137, a.memory.get(1600000, CTX));
        assertEquals(138, a.memory.get(1600001, CTX));
    }

    /** Typing fast: the next key goes down before the last one is up. */
    @Test public void theNewKeyIsReadWhileAnotherIsHeld() throws Exception {
        in = new Interpreter(a, "Common 9 one", false, new JSONArray().put(command(123, 0, "[1600000,384]")), CTX);
        a.input.keysHeld.add(136);
        a.input.frame(++a.frameCount);
        a.input.keysHeld.add(137);
        frame();
        assertEquals(137, a.memory.get(1600000, CTX));
    }

    /** A message, choices or text entry that finds another one open tries again in the next frame. */
    @Test public void aSecondDialogWaitsWithoutSpinning() throws Exception {
        a.choiceItems = new String[]{"open"};
        for (JSONObject second : new JSONObject[]{command(101, 0, "[]", "text"), command(102, 0, "[2]", "one", "two"), command(122, 0, "[1600005,3]")}) {
            in = new Interpreter(a, "Common 9 second", true, new JSONArray().put(second), CTX);
            a.frameCommands = 0;
            a.runInterpreter(in);
            assertEquals("commands of " + second, 1, a.frameCommands);
            assertEquals(1, in.waitFrames);
            assertFalse(in.finished());
        }
    }

    /** A second wait in the same frame is put off without using up the press: another event waiting for it still gets it. */
    @Test public void aWaitThatIsPutOffTakesNothing() throws Exception {
        a.input.press(Input.OK); a.input.keysTapped.add(137);
        in = new Interpreter(a, "Common 9 both", true, new JSONArray().put(command(123, 0, "[1600000,384]")).put(command(123, 0, "[1600001,144]")), CTX);
        a.input.frame(++a.frameCount);
        a.runInterpreter(in);
        Interpreter other = new Interpreter(a, "Common 8 confirm", true, new JSONArray().put(command(123, 0, "[1600000,144]")), new Memory.Ctx(0, -1, 8));
        a.runInterpreter(other);
        assertTrue("the press was lost", other.finished());
    }

    /** Events do not take the press from each other. */
    @Test public void twoEventsReadTheSamePress() throws Exception {
        a.input.keysTapped.add(137);
        a.input.frame(++a.frameCount);
        for (int id = 1; id <= 2; id++) {
            Interpreter each = new Interpreter(a, "Common " + id, true, new JSONArray().put(command(123, 0, "[1600000,384]")), new Memory.Ctx(0, -1, id));
            a.runInterpreter(each);
            assertTrue(each.finished());
        }
    }

    /** Without the wait flag the state of the key is read, as often as asked. */
    @Test public void aReadThatDoesNotWaitSeesTheKeyEveryTime() throws Exception {
        in = new Interpreter(a, "Common 9 state", false, new JSONArray().put(command(123, 0, "[1600000,256]")).put(command(123, 0, "[1600001,256]")), CTX);
        a.input.keysHeld.add(137);
        frame();
        assertTrue(in.finished());
        assertEquals(137, a.memory.get(1600000, CTX));
        assertEquals(137, a.memory.get(1600001, CTX));
    }
}
