package org.wolfnative.sample;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class GameLogTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private static String text(File f) throws Exception { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }

    private static JSONObject command(int code, String args, String... strings) throws Exception {
        return new JSONObject().put("code", code).put("depth", 0).put("args", new JSONArray(args)).put("strings", new JSONArray(strings));
    }

    /** An event that cannot go on: the log has the command, those around it, the values it used and the steps before. */
    @Test public void aStoppedEventIsExplained() throws Exception {
        MainActivity a = SaveTest.engine();
        File file = new File(folder.getRoot(), "log.txt");
        a.log = new GameLog(file);
        a.log.step("MAP 4 Town.mps");
        a.memory.set(2000007, 31, a.eventCtx(-1));
        JSONArray commands = new JSONArray().put(command(103, "[]", "before")).put(command(98765, "[2000007,5,8000100,1600004]", "勇者")).put(command(103, "[]", "after"));
        Interpreter in = new Interpreter(a, "Common 12 shop", true, commands, new Memory.Ctx(4, -1, 12));
        a.memory.set(1600003, 77, new Memory.Ctx(4, -1, 12));
        a.parallelCommon.put(12, in);
        a.runInterpreter(in);

        String log = text(file);
        for (String part : new String[]{"MAP 4 Town.mps", "ERROR Parallel event stopped: command 98765", "In Common 12 shop · line 1 · map 4, event -1, common 12", "   0: 103 [] [\"before\"]",
            " > 1: 98765 [2000007,5,8000100,1600004] [\"勇者\"]", "   2: 103 [] [\"after\"]", "2000007 = 31", "1600003 = 77", "1600004 = 0", "Interpreter$Unsupported", "at org.wolfnative.sample.Interpreter.execute"})
            assertTrue(part + " not in\n" + log, log.contains(part));
        assertFalse("reading 8000100 draws a random number", log.contains("8000100 ="));
        assertFalse("other empty ones are left out", log.contains("1600005 ="));
        assertTrue(a.haltedCommon.contains(12)); // the game goes on without it, as before
    }

    /** An event that never waits uses all the commands of a frame: said once, with the place. */
    @Test public void aLongLoopIsExplainedOnce() throws Exception {
        MainActivity a = SaveTest.engine();
        File file = new File(folder.getRoot(), "log.txt");
        a.log = new GameLog(file);
        JSONArray commands = new JSONArray().put(command(170, "[]")).put(command(103, "[]", "inside").put("depth", 1)).put(command(498, "[]"));
        Interpreter in = new Interpreter(a, "Common 9 endless", true, commands, new Memory.Ctx(4, -1, 9));
        a.runInterpreter(in);
        assertEquals(5, in.waitFrames);
        in.waitFrames = 0;
        a.runInterpreter(in);
        String log = text(file);
        assertEquals(log, 2, log.split("Long loop", -1).length);
        assertTrue(log, log.contains("Common 9 endless") && log.contains("Commands of Common 9 endless"));
        assertTrue(log, log.contains("Commands run after the long loop") && log.contains(" 9:1-2 9:1-2"));
    }

    @Test public void theCallersAreListed() throws Exception {
        MainActivity a = SaveTest.engine();
        Interpreter in = new Interpreter(a, "outer", false, new JSONArray().put(command(210, "[500012]")), a.eventCtx(-1));
        in.stack.push(new Interpreter.Frame(new JSONArray().put(command(103, "[]", "inner")), a.eventCtx(-1), "inner"));
        String report = in.report();
        assertTrue(report, report.indexOf("In inner") >= 0 && report.indexOf("Called from outer") > report.indexOf("In inner") && report.contains("210 [500012]"));
    }

    @Test public void repeatedStepsAreCountedAndOldOnesDropped() throws Exception {
        File file = new File(folder.getRoot(), "log.txt");
        GameLog log = new GameLog(file);
        for (int i = 0; i < 500; i++) log.step("same");
        assertFalse("written while playing", file.exists());
        log.flush();
        assertEquals(2, text(file).split("\n").length);
        assertTrue(text(file), text(file).contains("×500"));
        for (int i = 0; i < 1000; i++) log.step("step " + i);
        log.flush();
        assertEquals(2 + GameLog.STEPS, text(file).split("\n").length);
        assertTrue(text(file).endsWith("step 999\n"));
        log.flush();
        assertTrue("written twice", text(file).indexOf("step 999") == text(file).lastIndexOf("step 999"));
    }

    /** Phone, app and game are named beside every error, however long the game has been played, and at the end of what is sent. */
    @Test public void theDetailsAreNeverLost() throws Exception {
        File file = new File(folder.getRoot(), "log.txt");
        GameLog log = new GameLog(file);
        log.about("GAME Shop");
        for (int i = 0; i < 1000; i++) log.step("step " + i);
        log.error("broken", "detail", null);
        assertTrue(text(file), text(file).contains("GAME Shop"));
        assertTrue(text(file).indexOf("step 999") < text(file).indexOf("GAME Shop"));
        for (int i = 0; i < 300; i++) log.step("later " + i);
        java.util.Map<String, Integer> warnings = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 400; i++) warnings.put("warning " + i, 2);
        log.finish(warnings);
        String end = text(file).substring(text(file).lastIndexOf("later 299"));
        assertTrue("warnings pushed steps out", text(file).contains("later 0\n"));
        assertTrue(end, end.contains("GAME Shop") && end.contains("×2 warning 0\n") && end.contains("×2 warning 99\n") && !end.contains("warning 100"));
    }

    @Test public void theFileStaysSmallAndKeepsTheEnd() throws Exception {
        File file = new File(folder.getRoot(), "log.txt");
        GameLog log = new GameLog(file);
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 3000; i++) big.append("line ").append(i).append(" of a long error\n");
        for (int i = 0; i < 20; i++) log.error("number " + i, big.toString(), null);
        assertTrue(String.valueOf(file.length()), file.length() < GameLog.MAX_FILE + 2 * big.length());
        assertTrue(text(file).contains("ERROR number 19"));
        assertFalse(text(file).contains("ERROR number 0\n"));
        assertTrue("cut in the middle of a line", text(file).startsWith("line "));
    }

    /** "Save log" sends the game check before the log; as text (Android before 10) both are limited. */
    @Test public void theCheckIsSentBeforeTheLog() {
        assertEquals("the log", GameLog.outgoing("", "the log", false));
        assertEquals("check\n==== LOG ====\nthe log", GameLog.outgoing("check", "the log", true));
        String check = "first" + "c".repeat(50_000), log = "l".repeat(80_000) + "last";
        String whole = GameLog.outgoing(check, log, false);
        assertTrue(whole.startsWith(check) && whole.endsWith(log));
        String sent = GameLog.outgoing(check, log, true);
        assertEquals(GameLog.MAX_TEXT, sent.length());
        assertTrue(sent.startsWith(check.substring(0, GameLog.MAX_CHECK_TEXT) + "\n==== LOG ====\n"));
        assertTrue(sent.endsWith("last"));
        assertEquals(GameLog.MAX_TEXT, GameLog.outgoing("", log, true).length());
    }

    /** A log that cannot be written must not disturb the game. */
    @Test public void aLogThatCannotBeWrittenIsIgnored() throws Exception {
        GameLog log = new GameLog(folder.getRoot()); // a folder
        log.error("x", "y", new RuntimeException("z"));
        new GameLog(null).error("x", null, null);
    }
}
