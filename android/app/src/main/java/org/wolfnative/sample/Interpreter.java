package org.wolfnative.sample;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;

/**
 * Executes original WOLF event commands. One instance per running event (main, parallel or common).
 * Unknown commands or argument variants throw {@link Unsupported}; nothing is skipped silently.
 */
final class Interpreter {
    /** Opt-in execution trace (calls and shown pictures) for device diagnostics; null when off. */
    static java.util.function.Consumer<String> TRACE;
    private static String T(String es, String en) { return AppLanguage.tr(es, en); }

    static class Unsupported extends Exception {
        final int code;
        Unsupported(int code, String reason) { super(reason); this.code = code; }
    }

    /** A supported command that cannot run with the current values (index out of range, missing target...). */
    static final class StateError extends Unsupported {
        StateError(int code, String reason) { super(code, reason); }
    }

    /** Engine services used by the interpreter. */
    interface Host {
        Memory memory();
        JSONObject commonEvent(int id);
        /** Number of common events (Game.exe clamps relative calls to it). */
        default int commonEventCount() { return 0; }
        int commonEventId(String name);
        JSONArray mapEventPage(int eventId, int page);
        boolean message(Interpreter in, String text);
        boolean choices(Interpreter in, String[] options, boolean cancelable, int defaultIndex);
        /** 104: the choice being shown ends (forced-close branch, or the row under the cursor). */
        default void forceCloseChoice() {}
        void transfer(int target, int x, int y, int map) throws Exception;
        void picture(JSONObject c, Memory.Ctx ctx) throws Exception;
        void screenColor(int packed, int duration);
        /** 160/161/162 (ScreenTransition). executeTransition returns the frames to wait (0 = no Wait flag). */
        void setTransition(int type, int packed);
        /** False while a transition is running: Game.exe repeats 161 next frame (2.22 FUN_0045ce60). */
        boolean prepareTransition();
        /** -1 while a transition is running (162 repeats next frame, 2.22 FUN_0045ceb0); otherwise frames to wait. */
        int executeTransition();
        /** 130 args[4] (editor text): 0 No Transition, 16 Transition - No Fade, 32 Transition with Fade. */
        int transferTransition(int option);
        default void moveDuringEvents(boolean allowed) {}
        /** 241: the map uses another tileset. */
        default void switchTileset(int id) throws Exception {}
        /** 260 with -1: open a file or address with the shell, if this game's player allows it. */
        default void openAddress(String target) {}
        /** 270 operation 4 ("special"), sub-operation (flags >> 4) & 15. */
        default void partySpecial(int sub) {}
        void sound(JSONObject c, Memory.Ctx ctx) throws Exception;
        void route(JSONObject c, Memory.Ctx ctx) throws Exception;
        boolean routesPending();
        void effect(JSONObject c, Memory.Ctx ctx) throws Exception;
        /** 280 map shake; flags encode power, speed, orientation and stop. */
        void mapShake(int flags, int duration);
        int key(int flags, int keyCode) throws Unsupported;
        /** The frame of the game being run; -1 if not known. */
        default long frame() { return -1; }
        void autoInput(int flags, int keyCode) throws Unsupported;
        void inputToggle(int flags, int keyCode) throws Unsupported;
        /** 105 Force Close Message. */
        void closeMessage();
        /** 122 special code (WOLF 3.6); returns the text stored in the string variable, or null to leave it. */
        String specialCode(String code) throws Unsupported;
        /** 240 and 242 use different numbering for literals and variable references. */
        void chipSettings(int raw, int chip, int options) throws Unsupported;
        void eraseEvent(int eventId);
        default void eraseEvent(int eventId, int fadeFrames) { eraseEvent(eventId); }
        void reserve(int ceId);
        void returnToTitle();
        void endGame();
        void approximate(int code, String reason);
        /** Private file for a game save name such as "Save/System.sav". */
        java.io.File saveFile(String name);
        void saveGame(java.io.File file) throws Exception;
        void loadGame(java.io.File file) throws Exception;
        /** A file of the save folder was written without saveGame, exportFile and the like. */
        default void savesChanged() { }
        /** A save of this game, or one copied from the PC. */
        default JSONObject readSave(java.io.File file) throws java.io.IOException { return SaveFile.read(file, 932); }
        /** 270 Remove (0), Insert (1), Replace (2) member `position` (1 = hero, measured) or Remove Graphic (3). */
        void partyGraphic(int op, int position, String graphic) throws Exception;
        /** 124 "Character" information (event id, -2 hero) in the manual's item order. */
        /** Empty map. 124 returns -1 on an absent map event (all 18 items), including shadow. */
        default int characterInfo(int eventId, int item) { return eventId >= 0 ? -1 : 0; }
        /** Keyboard text input (Set String); false when the UI is busy. The host calls provideText. */
        boolean keyboard(Interpreter in, String initial, int maxLength, boolean cancelable);
        /** Text of a game file ("Data/..." path), "" when missing. */
        /** Text of a game file; null when it does not exist. */
        String gameFile(String path);
        void exportFile(String path, String content);
        /** 251 export: WOLF 2.0x writes every data from the first one and ignores the count (measured, csv_export). */
        default boolean csvExportIgnoresCount() { return false; }
        /** 251 CSV export starts with a UTF-8 byte order mark (3.739, UTF-8 game). */
        default boolean csvByteOrderMark() { return false; }
        /** Files of a game folder, one per line. */
        String folderList(String path);
        /** 124 "Picture Number" information. */
        int pictureInfo(int number, int item);
        /** WOLF 3.704+ 124 option 0x40: values after the picture effects (shift, zoom). */
        default int pictureInfo(int number, int item, boolean corrected) { return pictureInfo(number, item); }
        /** 124 "Position": item 1 event ID, 2/3 passable (tile / tile+event; 0 yes, 1 no), 4 uppermost chip, 5-7 layer chips, 8 uppermost tag, 9-11 layer tags. */
        int positionInfo(int x, int y, int item, boolean precise);
        /** 124 position with "screen coordinates" (item byte 0x80, WOLF 3.50+): x, y in screen pixels. */
        default int screenPositionInfo(int x, int y, int item) { return 0; }
        /** 177/178 (manual 04ev_control): the current screen stays as it is under the pictures, or moves again. */
        default void stillScene(boolean on) {}
        /** 1002 (Pro, manual 04ev_pro_command): ends the running main event (choices and text input included). */
        default void stopMainEvent() {}
        /** 1000 sub-commands 0/4 (Pro): the screen as a JPG (quality 85) or PNG file at a game path such as "Save/x.jpg". */
        default void screenshot(String path, boolean png) {}
        /** 1000 sub-commands 1/2/3 (Pro): make a folder, copy a file, delete a file (never inside Data). */
        default void fileCommand(int sub, String path, String other) {}
        /** 1000 sub-command 5 (Pro): every update (drawing included) stops for this many milliseconds. */
        default void haltMillis(int ms) {}
        /** 106 Debug Text (the PC player shows it in its debug window). */
        default void debugText(String text) {}
        /** 1000 sub-command 9 (Pro): pad vibration, strength 0-1000, milliseconds. */
        default void vibrate(int strength, int ms) {}
        /** 242: rewrites chips of the current map until the next map change (manual, Chip Management). */
        void overwriteChips(int layer, int x, int y, int width, int height, int raw, int chip) throws Exception;
        /** 124 "Other" information (0 current map ID, ...). */
        int otherInfo(int item, Memory.Ctx ctx);
        /** 281 Scroll Screen; returns frames to wait. */
        int scroll(int flags, int dx, int dy);
    }

    static final class Loop {
        final int depth, start;
        int remaining; // -1 = infinite
        Loop(int depth, int start, int remaining) { this.depth = depth; this.start = start; this.remaining = remaining; }
    }

    // Decode each reached instruction once, including when a parallel common event
    // starts a fresh frame. Never keep resolved variables, branch decisions or PCs here.
    private static final class Op {
        final JSONObject raw;
        final int code, depth;
        final JSONArray numbers, strings;
        int afterChildren;
        Op(JSONObject c) throws Exception {
            raw=c; code=c.getInt("code"); depth=c.getInt("depth");
            numbers=c.getJSONArray("args"); strings=c.getJSONArray("strings");
        }
    }
    // Values point only to individual commands, never to their owning JSONArray.
    private static final ThreadLocal<java.util.WeakHashMap<JSONArray,Op[]>> decoded =
        ThreadLocal.withInitial(java.util.WeakHashMap::new);
    static final class Frame {
        final JSONArray cmds;
        private Op[] ops;
        private Op decode(int at, JSONObject command) throws Exception {
            if (ops == null || ops.length != cmds.length()) {
                java.util.WeakHashMap<JSONArray,Op[]> cache = decoded.get();
                ops=cache.get(cmds);
                if (ops==null || ops.length != cmds.length()) {
                    ops=new Op[cmds.length()];
                    cache.put(cmds,ops);
                }
            }
            Op op=ops[at];
            if (op==null || op.raw!=command) ops[at]=op=new Op(command);
            return op;
        }
        final Memory.Ctx ctx;
        final String origin;
        int pc;
        // 111/401/499 in tight loops reuse the same nesting depths thousands of times.
        // Avoid allocating a map entry on each iteration. Keep unusual depths sparse.
        private int[] branches;
        private HashMap<Integer,Integer> deepBranches;
        void branch(int depth, int value) {
            if (depth < 0 || depth >= 16) {
                if (deepBranches == null) deepBranches = new HashMap<>();
                deepBranches.put(depth, value);
                return;
            }
            if (branches == null) {
                branches = new int[16];
                java.util.Arrays.fill(branches, Integer.MIN_VALUE);
            }
            branches[depth] = value;
        }
        int branch(int depth) {
            if (depth < 0 || depth >= 16)
                return deepBranches == null ? Integer.MIN_VALUE : deepBranches.getOrDefault(depth, Integer.MIN_VALUE);
            return branches == null ? Integer.MIN_VALUE : branches[depth];
        }
        final ArrayDeque<Loop> loops = new ArrayDeque<>();
        int returnAddress = -1, returnSlot = -1;
        Memory.Ctx returnCtx;
        Frame(JSONArray cmds, Memory.Ctx ctx, String origin) { this.cmds = cmds; this.ctx = ctx; this.origin = origin; }
    }

    static final int MAX_CALL_DEPTH = 300;
    /** Game.exe runs a call only while the caller's nesting level is below 501 (0x1f5). */
    static final int CALL_LEVELS = 501;
    static final int CHOICE_CANCEL = -3, NO_MATCH = -1;

    final Host host;
    final String name;
    final boolean background;
    final ArrayDeque<Frame> stack = new ArrayDeque<>();
    int waitFrames;
    /** 222 writes are dropped instead of written to the save file (GameCheck). */
    boolean discardSaves;
    /** The frame in which this event's last "wait for input" got its input. */
    private long inputFrame = -1;
    boolean blocked, waitRoutes;
    private int choiceDepth;
    private Frame choiceFrame;
    /** Slot (0-9) of each option shown: empty options are not shown (see case 102). */
    private int[] choiceSlots = new int[0];

    Interpreter(Host host, String name, boolean background, JSONArray commands, Memory.Ctx ctx) {
        this.host = host; this.name = name; this.background = background;
        stack.push(new Frame(commands, ctx, name));
    }

    boolean finished() { return stack.isEmpty(); }

    String location() {
        Frame f = stack.peek();
        if (f == null) return name;
        StringBuilder s = new StringBuilder(f.origin).append(T(" · línea ", " · line ")).append(Math.max(0, f.pc - 1));
        Iterator<Frame> it = stack.iterator();
        it.next();
        while (it.hasNext()) { Frame caller = it.next(); s.append(T("\n  llamado desde ", "\n  called from ")).append(caller.origin).append(T(" · línea ", " · line ")).append(Math.max(0, caller.pc - 1)); }
        return s.toString();
    }

    /** For the log of a long loop: the next commands run, as "event:first-last". */
    private StringBuilder path;
    private int pathLeft, pathEvent, pathAt;
    void followPath() { if (path == null) { path = new StringBuilder(); pathLeft = 5000; pathAt = -2; } }
    private void follow(Frame f) {
        if (f.ctx.ceId != pathEvent || f.pc != pathAt + 1) path.append(pathAt < 0 ? "" : "-" + pathAt).append(path.length() - path.lastIndexOf("\n") > 150 ? "\n" : " ").append(f.ctx.ceId).append(':').append(f.pc);
        pathEvent = f.ctx.ceId; pathAt = f.pc;
        if (--pathLeft == 0) path.append('-').append(pathAt);
    }
    /** What followPath asked for, once it is complete. */
    String takePath() {
        if (path == null || pathLeft > 0 || path.length() == 0) return null;
        String s = path.toString();
        path.setLength(0);
        return s;
    }

    /** For the log of a long loop: the commands and variables of the events it may be going round in. */
    String listing() {
        StringBuilder s = new StringBuilder();
        java.util.HashSet<JSONArray> seen = new java.util.HashSet<>();
        for (Frame f : stack) {
            if (!seen.add(f.cmds) || s.length() > 90000) continue;
            int at = Math.max(0, f.pc - 1);
            s.append("Commands of ").append(f.origin).append('\n');
            if (f != stack.peek()) values(s, f, at);
            for (int i = Math.max(0, at - 400); i < Math.min(f.cmds.length(), at + 400) && s.length() < 100000; i++) {
                JSONObject c = f.cmds.optJSONObject(i);
                if (c == null) continue;
                String line = c.optInt("code") + " " + c.optJSONArray("args") + " " + c.optJSONArray("strings");
                s.append(i == at ? " > " : "   ").append(i).append(": ");
                for (int d = c.optInt("depth"); d > 0; d--) s.append(' ');
                s.append(line.length() > 300 ? line.substring(0, 300) + "…" : line).append('\n');
            }
        }
        return s.toString();
    }

    /** For the log, in one line: where it is and what it waits for. */
    String status() {
        Frame f = stack.peek();
        if (f == null) return name + " (ended)";
        JSONObject c = f.cmds.optJSONObject(Math.max(0, f.pc - 1));
        return name + (f.origin.equals(name) ? "" : " > " + f.origin) + " · line " + Math.max(0, f.pc - 1) + " of " + f.cmds.length() + (c == null ? "" : ", command " + c.optInt("code") + " " + c.optJSONArray("args"))
            + (waitFrames > 0 ? ", waits " + waitFrames + " frames" : "") + (blocked ? ", waits for the player" : "") + (waitRoutes ? ", waits for movement" : "");
    }

    /** For the log: the command that failed among its neighbours, the variables it names, and who called it. */
    String report() { return report(true); }
    /** values: false from another thread, where reading variables could disturb the game. */
    String report(boolean values) {
        StringBuilder s = new StringBuilder();
        boolean top = true;
        for (Frame f : stack) {
            int at = Math.max(0, f.pc - 1);
            s.append(top ? "In " : "Called from ").append(f.origin).append(" · line ").append(at).append(" · map ").append(f.ctx.mapId).append(", event ").append(f.ctx.eventId).append(", common ").append(f.ctx.ceId).append('\n');
            for (int i = Math.max(0, top ? at - 6 : at); i < Math.min(f.cmds.length(), at + (top ? 4 : 1)); i++) {
                JSONObject c = f.cmds.optJSONObject(i);
                String line = c == null ? "?" : c.optInt("code") + " " + c.optJSONArray("args") + " " + c.optJSONArray("strings");
                s.append(i == at ? " > " : "   ").append(i).append(": ").append(line.length() > 600 ? line.substring(0, 600) + "…" : line).append('\n');
            }
            if (top && values) values(s, f, at);
            top = false;
        }
        return s.toString();
    }

    private void values(StringBuilder s, Frame f, int at) {
        JSONObject c = f.cmds.optJSONObject(at);
        JSONArray args = c == null ? null : c.optJSONArray("args");
        java.util.LinkedHashSet<Integer> addresses = new java.util.LinkedHashSet<>();
        for (int i = 0; args != null && i < args.length(); i++) if (args.optInt(i) >= 1000000) addresses.add(args.optInt(i));
        java.util.HashSet<Integer> named = new java.util.HashSet<>(addresses);
        if (f.ctx.ceId >= 0) for (int n = 0; n < 100; n++) addresses.add(1600000 + n);
        for (int address : addresses) {
            if (address >= 8000000 && address < 9000000) continue; // reading one draws a random number
            try {
                Memory m = host.memory();
                String value = m.isString(address, f.ctx) ? "\"" + m.getS(address, f.ctx) + "\"" : String.valueOf(m.get(address, f.ctx));
                if (!named.contains(address) && (value.equals("0") || value.equals("\"\""))) continue;
                if (!value.equals(String.valueOf(address))) s.append("   ").append(address).append(" = ").append(value.length() > 200 ? value.substring(0, 200) + "…" : value).append('\n');
            } catch (Exception notReadable) { s.append("   ").append(address).append(" = ? ").append(notReadable.getMessage()).append('\n'); }
        }
    }

    /** Advances one logic frame of waiting. */
    void frame() { if (waitFrames > 0) waitFrames--; }

    void resume() { blocked = false; }

    /**
     * Extra branches of Show Choices (flags bits 8-10): left key, right key, forced close (105). Each has its own
     * "402 [100/101/102]" case ("◇左キーの場合", "◇右キーの場合", "◇強制中断された場合" in Editor.exe); 402 is
     * matched like 401 (2.22 FUN_00467b80). Bits of the choice being shown.
     */
    int choiceKeys;
    static final int CHOICE_LEFT_KEY = 100, CHOICE_RIGHT_KEY = 101, CHOICE_FORCED = 102;

    /** One of the extra branches was taken: 100 left, 101 right, 102 forced close. */
    void chooseSpecial(int value) {
        if (choiceFrame != null) choiceFrame.branch(choiceDepth, value);
        choiceFrame = null;
        blocked = false;
    }

    void choose(int index) {
        if (choiceFrame != null) choiceFrame.branch(choiceDepth, index < 0 ? CHOICE_CANCEL : (index < choiceSlots.length ? choiceSlots[index] : index) + 2);
        choiceFrame = null;
        blocked = false;
    }

    void abort() { stack.clear(); blocked = false; waitFrames = 0; waitRoutes = false; }

    /** Commands whose meaning depends on their block (branches, loops, labels); validated by structure, not alone. */
    static final java.util.Set<Integer> CONTEXT_CODES = new java.util.HashSet<>(java.util.Arrays.asList(0, 99, 103, 170, 171, 172, 176, 179, 212, 213, 401, 402, 420, 421, 498, 499));

    /** Executes one command in isolation (compatibility validation, host in dry-run mode). Throws Unsupported. */
    void validate(JSONObject c, Memory.Ctx ctx) throws Exception {
        stack.clear();
        Frame f = new Frame(new JSONArray().put(c), ctx, name);
        stack.push(f);
        f.pc = 1;
        try { checked(f, c); } finally { stack.clear(); blocked = false; waitFrames = 0; waitRoutes = false; flushPartialSave(); }
    }

    /** Runs commands until a wait, a block, the budget or the end. */
    /** Runs until a wait, a block or the end, or until budget commands ran; returns how many commands ran. */
    int run(int budget) throws Exception {
        try { return runCommands(budget); }
        finally { flushPartialSave(); }
    }

    private int runCommands(int budget) throws Exception {
        int ran = 0;
        while (!stack.isEmpty() && ran < budget) {
            if (blocked || waitFrames > 0) return ran;
            if (waitRoutes) { if (host.routesPending()) return ran; waitRoutes = false; }
            Frame f = stack.peek();
            if (f.pc >= f.cmds.length()) { pop(); continue; }
            ran++;
            if (pathLeft > 0) follow(f);
            checked(f, f.cmds.getJSONObject(f.pc++));
        }
        return ran;
    }

    private void pop() {
        Frame done = stack.pop();
        if (done.returnAddress >= 0 && done.returnSlot >= 0) {
            Memory m = host.memory();
            int slot = 1600000 + done.returnSlot;
            if (m.isString(slot, done.ctx)) m.setS(done.returnAddress, m.getS(slot, done.ctx), done.returnCtx);
            else m.set(done.returnAddress, m.get(slot, done.ctx), done.returnCtx);
        }
    }

    /**
     * A command whose count or mode field asks for more arguments than it carries. Game.exe reads its arguments with
     * an unchecked vector index (2.22 FUN_004ce990: begin()[n], VS2003 STL; size in FUN_004ce080), so it reads
     * whatever memory follows: there is no defined result to reproduce. The event stops, as with an unsupported command.
     */
    private void checked(Frame f, JSONObject c) throws Exception {
        try { execute(f, f.decode(f.pc-1,c)); }
        catch (org.json.JSONException e) {
            String why = String.valueOf(e.getMessage());
            // Index past the end: "JSONArray[n] not found." (org.json on the PC) or "Index n out of range [0..m)" (Android)
            if (!why.matches("JSONArray\\[-?\\d+\\] not found\\.|Index -?\\d+ out of range.*")) throw e;
            throw new Unsupported(c.optInt("code"), T("El comando lee más argumentos de los que trae (", "The command reads more arguments than it has (") + c.optJSONArray("args").length() + T(" números, ", " numbers, ")
                    + c.optJSONArray("strings").length() + T(" cadenas); Game.exe leería memoria fuera del comando: ", " strings); Game.exe would read memory outside the command: ") + e.getMessage());
        }
    }

    private void execute(Frame f, Op instruction) throws Exception {
        Memory m = host.memory();
        JSONObject c=instruction.raw;
        int code=instruction.code, depth=instruction.depth;
        JSONArray a=instruction.numbers, s=instruction.strings;
        if (partialFile != null && !keepsPartialSave(code)) flushPartialSave();
        switch (code) {
            case 0: case 99: case 103: case 212: break;
            case 106: host.debugText(m.expand(s.optString(0, ""), f.ctx)); break;
            case 107: break;
            case 101:
                if (!host.message(this, m.expand(s.optString(0, ""), f.ctx))) { f.pc--; waitFrames = 1; return; } // another one is open
                blocked = true; break;
            case 102: {
                // Empty options are not shown, and the others keep their slot: My Cool Maid's 10-slot question menu
                // (5 questions, 4 empty slots, "I have nothing to ask." in slot 10) shows 6 rows in the PC player
                // (2.22), and choosing the last row runs case 10.
                // The emptiness test is on the EXPANDED text: 2.22 FUN_00450200 expands every option (FUN_004cc4c0)
                // before handing it to the window, so Chamber CE219's third option "\cself[5]" (empty outside the
                // shop) leaves no blank row under "Pass".
                int count = Math.min(a.getInt(0) & 15, s.length()), shown = 0;
                int[] slots = new int[count];
                String[] expanded = new String[count];
                for (int i = 0; i < count; i++) {
                    expanded[i] = m.expand(s.getString(i), f.ctx);
                    if (!expanded[i].isEmpty()) slots[shown++] = i;
                }
                String[] options = new String[shown];
                for (int i = 0; i < shown; i++) options[i] = expanded[slots[i]];
                int preset = m.get(9000007, f.ctx), cursor = -1;
                for (int i = 0; i < shown; i++) if (slots[i] == preset) cursor = i;
                choiceKeys = a.getInt(0) & 0x700;
                if (!host.choices(this, options, hasCase(f, depth, 421), cursor)) { f.pc--; waitFrames = 1; return; }
                choiceSlots = java.util.Arrays.copyOf(slots, shown);
                choiceFrame = f; choiceDepth = depth; blocked = true; break;
            }
            case 111: {
                int count = a.getInt(0) & 15, chosen = NO_MATCH;
                for (int i = 0; i < count; i++) {
                    // Bit 0x10 of the operator: the right side is a literal even at 1000000+ (Game.exe 2.22 FUN_00452de0,
                    // 3.69 FUN_009eb320); otherwise it is read like any variable-or-value field.
                    int op = a.getInt(3 + i * 3), lhs = m.get(a.getInt(1 + i * 3), f.ctx);
                    int rhs = (op & 0x10) != 0 ? a.getInt(2 + i * 3) : m.get(a.getInt(2 + i * 3), f.ctx);
                    if (Memory.compare(lhs, rhs, op & 15)) { chosen = i + 1; break; }
                }
                f.branch(depth, chosen); break;
            }
            case 112: f.branch(depth, stringCondition(f, a, s)); break;
            case 401: case 402: case 420: case 421: {
                if (f.branch(depth) != caseValue(code, a)) skipChildren(f, depth);
                break;
            }
            case 499: f.branch(depth, Integer.MIN_VALUE); break;
            case 121: variable(f, a); break;
            case 122: string(f, a, s); break;
            case 123: {
                int flags = a.optInt(1, 0);
                // Wait For Input (bit 7 of the options byte): the command repeats every frame until a key fires.
                boolean waits = (flags & 0x80) != 0 && ((flags & 0xF00) != 0x300 || flags >>> 16 == 1);
                // What one wait took never answers the event's next one: Game.exe reads the keys for a waiting command from
                // the frame after the one it is reached in (3.739 0xA19FE0, as documented by CrySirror). Without it, a loop
                // that takes a letter or a click and goes back to wait read the same press for ever.
                long now = host.frame();
                int value = waits && now >= 0 && now == inputFrame ? 0 : host.key(flags, a.optInt(2, 0)); // reading a press uses it up
                if (waits && value == 0) { f.pc--; waitFrames = 1; return; }
                if (waits) inputFrame = now;
                if (TRACE != null && value != 0) TRACE.accept("KEY 0x" + Integer.toHexString(flags) + " -> " + value + " @ " + f.origin + ":" + (f.pc - 1));
                m.set(a.getInt(0), value, f.ctx);
                break;
            }
            case 104: host.forceCloseChoice(); break;
            case 105: host.closeMessage(); break;
            case 240: {
                int raw = a.getInt(0);
                host.chipSettings(raw, m.get(raw, f.ctx), raw == -1000000 ? 0 : a.getInt(1));
                break;
            }
            // Overwrite Map Chips (chip_management.hexpat): layer, x, y, width, height, chip.
            case 242: host.overwriteChips(m.get(a.getInt(0), f.ctx), m.get(a.getInt(1), f.ctx), m.get(a.getInt(2), f.ctx),
                m.get(a.getInt(3), f.ctx), m.get(a.getInt(4), f.ctx), a.getInt(5), m.get(a.getInt(5), f.ctx)); break;
            case 125: host.autoInput(a.optInt(0), m.get(a.optInt(1), f.ctx)); break;
            case 126: host.inputToggle(a.optInt(0), m.get(a.optInt(1), f.ctx)); break;
            case 130: {
                // Target: -1 hero, >= 0 map event, or a variable whose value -1 means this (calling) event (manual: Transfer).
                int target = a.getInt(0);
                if (target == -10001) {
                    int position = m.get(a.getInt(1), f.ctx);
                    Object map = m.db[2].get(7, position, 0), x = m.db[2].get(7, position, 1), y = m.db[2].get(7, position, 2);
                    if (!(map instanceof Number) || !(x instanceof Number) || !(y instanceof Number))
                        throw new StateError(130, T("Posicion guardada inexistente ", "Saved position does not exist: ") + position);
                    int delay = host.transferTransition(a.optInt(4, 0));
                    if (delay < 0) { f.pc--; waitFrames = 1; return; }
                    waitFrames = delay;
                    host.transfer(-1, ((Number) x).intValue(), ((Number) y).intValue(), ((Number) map).intValue());
                    break;
                }
                // GamePro 3.717: a literal target is -1 hero, -2 this event, -3 and
                // below follower 1, 2...; a target read from a variable is -1 this event, -2 hero, -3 follower 1 (as 124).
                // A missing event or follower is ignored. Internal form for host.transfer: -1 hero, >= 0 event, <= -3 follower.
                if (target >= 1000000) {
                    target = m.get(target, f.ctx);
                    if (target == -1) target = f.ctx.eventId >= 0 ? f.ctx.eventId : -2; else if (target == -2) target = -1;
                } else if (target == -2) target = f.ctx.eventId >= 0 ? f.ctx.eventId : -2;
                if (target == -2) break; // "this event" from a common event run without one: nothing to move
                if (target == -1) {
                    int delay = host.transferTransition(a.optInt(4, 0));
                    if (delay < 0) { f.pc--; waitFrames = 1; return; }
                    waitFrames = delay;
                }
                host.transfer(target, m.get(a.getInt(1), f.ctx), m.get(a.getInt(2), f.ctx), m.get(a.getInt(3), f.ctx));
                break;
            }
            case 140: host.sound(c, f.ctx); break;
            case 150: host.picture(c, f.ctx); break;
            case 151: host.screenColor(a.getInt(0), m.get(a.getInt(1), f.ctx)); break;
            case 160: host.setTransition(a.getInt(0), a.optInt(1, 0)); break;
            case 161: if (!host.prepareTransition()) { f.pc--; waitFrames = 1; return; } break;
            case 162: {
                int wait = host.executeTransition();
                if (wait < 0) { f.pc--; waitFrames = 1; return; }
                if (wait > 0) waitFrames = wait;
                break;
            }
            case 170: f.loops.push(new Loop(depth, f.pc, -1)); break;
            case 179: {
                int count = m.get(a.getInt(0), f.ctx);
                if (count <= 0) { f.pc = loopEnd(f, depth) + 1; break; }
                f.loops.push(new Loop(depth, f.pc, count)); break;
            }
            case 498: {
                Loop loop = f.loops.peek();
                if (loop == null || loop.depth != depth) throw new Unsupported(code, T("Fin de bucle sin inicio correspondiente", "Loop end without a matching start"));
                if (loop.remaining < 0 || --loop.remaining > 0) f.pc = loop.start; else f.loops.pop();
                break;
            }
            case 171: {
                Loop loop = f.loops.poll();
                if (loop == null) break; // orphan 171 falls through in 2.22 and 3.691
                f.pc = loopEnd(f, loop.depth) + 1; break;
            }
            case 176: {
                Loop loop = f.loops.peek();
                if (loop == null) break; // likewise for 176
                f.pc = loopEnd(f, loop.depth); break;
            }
            case 172: pop(); break;
            case 173: {
                // Erase Event (manual: "Erases the specified event"; wolfrpg-map-parser erase_event: [event, fade frames]).
                // -2 = this event (map events erase themselves with it: 135 times in Twelve Races, 103 in Claire), which
                // also ends it here as before. Any other value names a map event (common events tidy the map with it:
                // Yukino CE53 lines 229-231 erase events 2-4 at the start of the day) and the running event goes on.
                // It used to end the caller too, so Yukino's new day stopped on a black screen before its first line.
                int target = a.optInt(0, -2), fade = a.optInt(1, 0);
                // A map event (>= 0) fades: opacity = base * left / frames, erased when nothing is left (2.22 FUN_0045d2f0,
                // FUN_004a58e0, per frame FUN_004474a0).
                if (target == -2) { host.eraseEvent(f.ctx.eventId); stack.clear(); }
                else host.eraseEvent(m.get(target, f.ctx), Math.max(0, m.get(fade, f.ctx)));
                break;
            }
            case 174: stack.clear(); host.returnToTitle(); break;
            case 175: stack.clear(); host.endGame(); break;
            // Wait 0 (or negative) takes no frame; wait n takes n frames (2.22 FUN_0045d580).
            case 180: waitFrames = Math.max(0, m.get(a.getInt(0), f.ctx)); break;
            case 201:
                host.route(c, f.ctx);
                JSONArray routeHeader = c.optJSONArray("routeHeader");
                if (routeHeader != null && (routeHeader.optInt(5) & 4) != 0) waitRoutes = true;
                break;
            case 202: waitRoutes = true; break;
            case 210: case 211: call(f, code, a, s, 1); break;
            case 300: {
                if (a.getInt(0) != 0) throw new Unsupported(code, T("Variante de llamada por nombre ", "Call by name variant ") + a.getInt(0));
                int id = host.commonEventId(m.expand(s.optString(0, ""), f.ctx));
                // The PC player ignores calls to names that no longer exist (games ship many of them).
                if (id < 0) { host.approximate(code, T("Llamada ignorada a evento común inexistente: ", "Ignored call to a common event that does not exist: ") + s.optString(0, "")); break; }
                callCommon(f, id, a, 1, s, 1);
                break;
            }
            case 213: jump(f, m.expand(s.optString(0, ""), f.ctx)); break;
            case 250: database(f, a, s); break;
            case 251: csv(f, a, s); break;
            case 252: dataRows(f, a, s); break;
            case 255: xyArray(f, a, s); break;
            case 257: xyRows(f, a, s); break;
            case 177: case 178: host.stillScene(code == 177); break;
            case 1000: proCommand(f, a, s); break;
            // 1001 Pro "restart the game (arguments kept)": the game starts over; Wolfrium has no Data/_NetDownloadData step.
            case 1001: stack.clear(); host.approximate(code, T("Reinicio del juego como vuelta al título", "Game restart done as a return to the title")); host.returnToTitle(); break;
            case 1002: host.stopMainEvent(); break;
            case 124: variableEx(f, a); break;
            case 220: {
                java.io.File file = host.saveFile(saveName(a.getInt(1), f.ctx));
                int mode = a.getInt(0);
                if (mode == 0) host.saveGame(file);
                else if (mode == 1) { if (file.exists()) { stack.clear(); host.loadGame(file); } }
                else throw new Unsupported(code, T("Variante de guardado ", "Save variant ") + mode);
                break;
            }
            case 221: case 222: saveVariable(f, code, a); break;
            case 270: {
                // Party Graphics (manual; operations from wolfrpg-map-parser party_graphics_command): low nibble 0 Remove,
                // 1 Insert, 2 Replace, 3 Remove Graphic, 4 Special; 0x100: graphic from a string variable. Member 1 is the
                // hero (measured in Misao's Game.exe; member 0 is an error there).
                int flags = a.getInt(0), op = flags & 15;
                if (op <= 3) {
                    int position = op == 3 ? 0 : m.get(a.getInt(1), f.ctx);
                    String graphic = (flags & 0x100) != 0 ? (a.length() > 2 ? m.getS(a.getInt(2), f.ctx) : "") : s != null ? s.optString(0, "") : "";
                    host.partyGraphic(op, position, graphic);
                } else if (op == 4) host.partySpecial((flags >> 4) & 15); // 2.22 FUN_00465d90
                else throw new Unsupported(code, T("Operación de grupo 0x", "Party operation 0x") + Integer.toHexString(flags));
                break;
            }
            // 230/231: characters keep (or stop) their own movement while an event runs (2.22 FUN_004602c0/e0 set the
            // flag read by the movement update FUN_00445a90/FUN_004474a0).
            case 230: case 231: host.moveDuringEvents(code == 230); break;
            case 241: host.switchTileset(m.get(a.getInt(0), f.ctx)); break;
            case 260: {
                // 2.22 FUN_00465a00: with -1 the player calls ShellExecuteA on the string, but only when the edition
                // check passes (Pro; free 2.23 and 2.2961 players skip it). Other values call into a DLL.

                // WOLF 3 manual (04ev_download, 04ev_download_pro): 260 is Download; args[1] is the string variable for the
                // text, and Pro adds -4 "open the URL in the browser". Wolfrium does not go online: a download ends as a
                // failed one (Sys48 -1, the string variable unchanged).
                int to = a.optInt(1);
                if (to == -1 || to == -4) host.openAddress(m.expand(s == null ? "" : s.optString(0, ""), f.ctx));
                else { host.approximate(code, T("Descarga sin red: termina como fallida", "Download without network: ends as failed")); m.set(9000048, -1, f.ctx); }
                break;
            }
            case 280: host.mapShake(a.getInt(0), m.get(a.optInt(1), f.ctx)); break;
            case 281: waitFrames = Math.max(waitFrames, host.scroll(a.getInt(0), m.get(a.optInt(1), f.ctx), m.get(a.optInt(2), f.ctx))); break;
            case 290: host.effect(c, f.ctx); break;
            default: throw new Unsupported(code, T("Comando pendiente", "Command not implemented yet"));
        }
    }

    private static void skipChildren(Frame f, int depth) throws Exception {
        Op branch = f.ops[f.pc-1];
        if (branch.afterChildren != 0) { f.pc=branch.afterChildren; return; }
        while (f.pc < f.cmds.length() && f.cmds.getJSONObject(f.pc).getInt("depth") > depth) f.pc++;
        branch.afterChildren=f.pc;
    }

    /** True when the branch block starting at pc contains a case command with this code at the same depth. */
    private static boolean hasCase(Frame f, int depth, int caseCode) throws Exception {
        for (int i = f.pc; i < f.cmds.length(); i++) {
            JSONObject c = f.cmds.getJSONObject(i);
            int d = c.getInt("depth"), code = c.getInt("code");
            if (d < depth || d == depth && code == 499) return false;
            if (d == depth && code == caseCode) return true;
        }
        return false;
    }

    private static int loopEnd(Frame f, int depth) throws Exception {
        for (int i = f.pc; i < f.cmds.length(); i++) {
            JSONObject c = f.cmds.getJSONObject(i);
            if (c.getInt("code") == 498 && c.getInt("depth") == depth) return i;
        }
        throw new Unsupported(498, T("Bucle sin final", "Loop without an end"));
    }

    private void jump(Frame f, String label) throws Exception {
        for (int i = 0; i < f.cmds.length(); i++) {
            JSONObject c = f.cmds.getJSONObject(i);
            if (c.getInt("code") == 212 && host.memory().expand(c.getJSONArray("strings").optString(0, ""), f.ctx).equals(label)) {
                enterLabel(f,i,c.getInt("depth"));
                f.pc = i + 1;
                return;
            }
        }
        // Games ship with leftover jumps like this one (also with an empty name); the event goes on with the next command.
        host.approximate(213, T("Salto ignorado a una etiqueta inexistente: ", "Ignored jump to a label that does not exist: ") + label);
    }

    /** What a branch has chosen when it runs this case (401, 402, 420 or 421). */
    private static int caseValue(int code, JSONArray args) throws Exception { return code <= 402 ? args.getInt(0) : code == 420 ? NO_MATCH : CHOICE_CANCEL; }

    /** A label may skip a loop opener or change loops without changing indentation.
     * A counted loop entered that way runs only the remainder of this iteration.
     * Active ancestors retain their counters.
     * The branches around the label count as taken in the case that holds it: when that case ends, the others are
     * skipped. With the state from before the jump, an "else" that jumps into its "if" ran again for ever (name entry
     * of "MY…", common 562). */
    private static void enterLabel(Frame f, int dest, int depth) throws Exception {
        if (depth <= 0) { f.loops.clear(); return; }
        ArrayDeque<Loop> enclosing = new ArrayDeque<>();
        // Walk up the lexical parents. A branch marker/closer at a given depth
        // also rules out any earlier sibling loop at that same depth.
        for (int j=dest-1; j>=0 && depth>0; j--) {
            JSONObject cmd=f.cmds.getJSONObject(j);
            int d=cmd.getInt("depth");
            if (d>=depth) continue;
            depth=d;
            int code=cmd.getInt("code");
            if (code==401 || code==402 || code==420 || code==421) f.branch(d, caseValue(code, cmd.getJSONArray("args")));
            if (code!=170 && code!=179) continue;
            Loop active=null;
            for (Loop loop:f.loops) if (loop.start==j+1) { active=loop; break; }
            enclosing.addLast(active!=null ? active : new Loop(d,j+1,code==170 ? -1 : 1));
        }
        f.loops.clear();
        f.loops.addAll(enclosing);
    }

    /**
     * 112 Condition (String), layout from wolfrpg-map-parser condition_string.hexpat: args[0] low nibble = case count
     * (0x10 else case); each case is u24 variable + operator byte (bits 4-7: 0 ==, 1 !=, 2 includes, 3 starts with,
     * WOLF 3: 4 does not include, 5 ends with, 6 regular expression matching the whole text — measured on GamePro
     * 3.717 with strcond4/5/6, regex;
     * bit 0: compare with a string variable taken in order from the values after the cases, otherwise the literal
     * string of that case).
     */
    private int stringCondition(Frame f, JSONArray a, JSONArray s) throws Exception {
        Memory m = host.memory();
        int count = a.getInt(0) & 15, value = 1 + count;
        for (int i = 0; i < count; i++) {
            int raw = a.getInt(1 + i), opByte = raw >>> 24, op = (opByte >> 4) & 15;
            if ((opByte & 0x0E) != 0 || op > 6) throw new Unsupported(112, T("Operador de cadena 0x", "String operator 0x") + Integer.toHexString(opByte));
            String lhs = m.getS(raw & 0xFFFFFF, f.ctx);
            String rhs = (opByte & 1) != 0 ? m.getS(a.getInt(value++), f.ctx) : m.expand(s.optString(i, ""), f.ctx);
            boolean ok;
            switch (op) {
                case 0: ok = lhs.equals(rhs); break;
                case 1: ok = !lhs.equals(rhs); break;
                case 2: ok = !rhs.isEmpty() && lhs.contains(rhs); break; // contains "" is false
                case 4: ok = rhs.isEmpty() || !lhs.contains(rhs); break; // the negation of 2: "" never included
                case 5: ok = !rhs.isEmpty() && lhs.endsWith(rhs); break;
                case 6: {
                    // An invalid expression stops the PC player with an error box; here it is a failed case.
                    try { ok = java.util.regex.Pattern.compile(rhs).matcher(lhs).matches(); }
                    catch (java.util.regex.PatternSyntaxException e) { host.approximate(112, T("Expresión regular no válida: ", "Invalid regular expression: ") + rhs); ok = false; }
                    break;
                }
                // Measured in Yukino's Game.exe: "starts with" an empty text is FALSE ("2/l5"
                // takes the else case of CE145 line 121). Java's startsWith("") is true, which made every composite-CG
                // costume layer use 1 variant (wrong clothes, e.g. Coffee Shop 2: h001/l005 instead of h002/l009).
                default: ok = !rhs.isEmpty() && lhs.startsWith(rhs); break;
            }
            if (ok) return i + 1;
        }
        return NO_MATCH;
    }

    /**
     * 121. args: X, Y, Z, flags[, range]. flags: 0x2 real-number calculation, 0x4/0x8 Y/Z literal,
     * 0x10/0x20/0x40 X/Y/Z indirect, bits 8-11 assignment, bits 12-15 calculation, 0x10000 range X..X+args[4].
     * Bit 0x1 is "Bound Result to ±999999" (first option of the manual, before "Real Number Calculation" 0x2).
     * Assignment 9 takes the two vector components directly. Sin and cos use the calculated angle.
     */
    private void variable(Frame f, JSONArray a) throws Exception {
        Memory m = host.memory();
        Memory.Ctx c = f.ctx;
        int x = a.getInt(0), y = a.getInt(1), z = a.getInt(2), flags = a.getInt(3);
        int assign = (flags >> 8) & 15, calc = (flags >> 12) & 15;
        if ((flags & ~0x1FF7F) != 0 || assign > 11 || calc > 9 && !(assign >= 9 && calc == 15))
            throw new Unsupported(121, T("Operación de variable no implementada: 0x", "Variable operation not implemented: 0x") + Integer.toHexString(flags));
        int range = (flags & 0x10000) != 0 ? Math.max(0, a.optInt(4, 0)) : 0;
        // The original signed loop cannot terminate at INT_MAX. Check before any writes.
        if (range == Integer.MAX_VALUE || (long)x + range > Integer.MAX_VALUE)
            throw new StateError(121, T("El rango de variables desborda el contador de 32 bits", "The variable range overflows the 32-bit counter"));
        int last = x + range;
        // Direct constant assignments can skip holes in the address map. Never
        // skip dynamic operands: even a read can advance the random generator.
        boolean constantRange = range > 0 && (flags & 0x70) == 0 && calc != 6 &&
                ((flags & 4) != 0 || y < 1000000) && ((flags & 8) != 0 || z < 1000000);
        for (int slot = x; ; slot++) {
            if (constantRange) {
                slot = Memory.nextNumericTarget(slot);
                if (slot > last) break;
            }
            // 00453720 resolves the indexed destination first and re-reads both
            // operands for each element, including aliases and random calls.
            int target = (flags & 0x10) == 0 ? slot : m.get(slot, c);
            // The random-call region has a read side effect but no writeable
            // destinations. Avoid retaining a separate warning per address.
            if (constantRange && target >= 8000000 && target < 9000000) m.get(target, c);
            else assignVariable(m, c, target, y, z, flags, assign, calc);
            if (slot == last) break;
        }
    }

    private static final double WOLF_PI = 3.1415926535; // Game222.exe 007d1028

    private static void assignVariable(Memory m, Memory.Ctx c, int target, int y, int z, int flags,
                                       int assign, int calc) throws Unsupported {
        double yv = (flags & 4) != 0 ? y : m.get((flags & 0x20) != 0 ? m.get(y, c) : y, c);
        double zv = (flags & 8) != 0 ? z : m.get((flags & 0x40) != 0 ? m.get(z, c) : z, c);
        boolean real = (flags & 2) != 0;
        double rhs;
        switch (calc) {
            case 15: rhs = yv; break;
            case 0: rhs = yv + zv; break;
            case 1: rhs = yv - zv; break;
            case 2: rhs = yv * zv; break;
            // y / 0 and y % 0 divide by 1 (Game.exe 2.22 FUN_00453720, 3.69 FUN_009ebdd0: "if (z == 0) z = 1").
            case 3: rhs = zv == 0 ? yv : real ? yv / zv : (double) ((long) yv / (long) zv); break;
            case 4: rhs = zv == 0 ? 0 : (long) yv % (long) zv; break;
            case 5: rhs = (long) yv & (long) zv; break;
            // WOLF 3 only (3.69 FUN_009ebdd0; absent in 2.22): OR, XOR, shift (z < 0 shifts right by |z|).
            case 7: rhs = (int) yv | (int) zv; break;
            case 8: rhs = (int) yv ^ (int) zv; break;
            case 9: rhs = zv < 0 ? (int) yv >> ((int) -zv & 31) : (int) yv << ((int) zv & 31); break;
            case 6: {
                rhs = m.random.between((int)yv, (int)zv);
                break;
            }
            default: throw new Unsupported(121, T("Cálculo de variable no implementado: ", "Variable calculation not implemented: ") + calc);
        }
        double cur = m.get(target, c), result;
        switch (assign) {
            case 0: result = rhs; break;
            case 1: result = cur + rhs; break;
            case 2: result = cur - rhs; break;
            case 3: result = cur * rhs; break;
            case 4: result = rhs == 0 ? cur : real ? cur / rhs : (double) ((long) cur / (long) rhs); break;
            // x %= 0 gives 0 while x /= 0 keeps x (measured in WOLF 2.0x/2.20/2.22/3.69).
            case 5: result = rhs == 0 ? 0 : (long) cur % (long) rhs; break;
            case 6: result = Math.max(cur, rhs); break;
            case 7: result = Math.min(cur, rhs); break;
            case 8: result = Math.abs(rhs); break;
            // Angle[x10] of the slope given by the X vector (Y) and the Y vector (Z, down positive).
            case 9:
                result = Math.floorMod((int)(Math.atan2(zv,yv) / WOLF_PI * 1800),3600);
                break;
            default:
                double radians = m.earlyPlayer ? (float)(rhs * WOLF_PI) / 1800f : rhs * WOLF_PI / 1800;
                result = (assign == 10 ? Math.sin(radians) : Math.cos(radians)) * 1000;
                if (m.earlyPlayer) result = (float)result;
                break;
        }
        if ((flags & 1) != 0) result = Math.max(-999999, Math.min(999999, result));
        // Results saturate at +-2000000000, computed without int overflow (1.5e9 + 1.5e9 = 2e9, = 2147483647 gives
        // 2e9), in map and common events alike (measured in WOLF 2.0x/2.20/2.22/3.69).
        result = Math.max(-2000000000, Math.min(2000000000, result));
        m.set(target, (int) result, c);
    }

    /** Assignment operators of 121/124 in Game.exe: 64-bit + - *, clamped to +-2000000000; / and % by 0 use 1. */
    static int applyOpClamped(int op, int current, int value) {
        long r;
        switch (op) {
            case 0: r = value; break;
            case 1: r = (long) current + value; break;
            case 2: r = (long) current - value; break;
            case 3: r = (long) current * value; break;
            case 4: r = current / (value == 0 ? 1 : value); break;
            case 5: r = current % (value == 0 ? 1 : value); break;
            case 6: r = Math.max(current, value); break;
            case 7: r = Math.min(current, value); break;
            default: r = Math.abs((long) value);
        }
        return (int) Math.max(-2000000000L, Math.min(2000000000L, r));
    }

    static int applyOp(int op, int current, int value) {
        switch (op) {
            case 0: return value;
            case 1: return current + value;
            case 2: return current - value;
            case 3: return current * value;
            case 4: return value == 0 ? current : current / value;
            case 5: return value == 0 ? current : current % value;
            case 6: return Math.max(current, value);
            case 7: return Math.min(current, value);
            default: return Math.abs(value);
        }
    }

    /**
     * 250 database operation. args: type, data, field, flags, value. strings: literal, type, data, field names.
     * flags: bits 0-3 source (0 value/variable, 2 literal string); 4-7 op (as 121); 8-9 database (0 CDB, 1 SDB, 2 UDB);
     * 0x1000 read DB into variable; 0x10000/0x20000/0x40000 type/data/field given by name.
     * Special indices: data -1 reads the data count, field -1 the field count, field -2 writes every field.
     * Layout inferred from Sample 3.6 and WOLF 2.22 data and confirmed by matching type names; not documented upstream.
     */
    private static String dbKind(int which) { return new String[]{T("BD variable", "Variable DB"), T("BD de sistema", "System DB"), T("BD de usuario", "User DB")}[which]; }
    private static String dbLocation(int which, Memory.Database d, int type, int data, int field) {
        return dbKind(which) + " " + d.typeNames.get(type) + " [" + data + "," + field + "]";
    }

    private void database(Frame f, JSONArray a, JSONArray s) throws Exception {
        Memory m = host.memory();
        Memory.Ctx c = f.ctx;
        int flags = a.getInt(3), source = flags & 14, op = (flags >> 4) & 15, which = (flags >> 8) & 3;
        if ((flags & ~0x713F3) != 0 || which == 3 || op > 7)
            throw new Unsupported(250, T("Operación de BD no implementada: 0x", "Database operation not implemented: 0x") + Integer.toHexString(flags));
        // Bit 0 (db_management.hexpat "use_variable_as_reference", the editor's "Use Variable[X]" as in Set Variable+):
        // the variable to read into / write from is the one whose number is stored in the given variable.
        int valueAddress = (flags & 1) != 0 ? m.get(a.optInt(4), c) : a.optInt(4); // absent for Reset (4 args)
        Memory.Database d = m.db[which == 0 ? 1 : which == 1 ? 2 : 0];
        // 250 accepts names from string variables even with the literal "Name" checkbox off.
        // Resolve before writing the destination: it may also hold the name being looked up.
        int typeArg = a.getInt(0), dataArg = a.getInt(1), fieldArg = a.getInt(2);
        boolean typeName = (flags & 0x10000) != 0 || m.isString(typeArg, c);
        boolean dataName = (flags & 0x20000) != 0 || m.isString(dataArg, c);
        boolean fieldName = (flags & 0x40000) != 0 || m.isString(fieldArg, c);
        // A location taken from variables: an operator it does not suit depends on their values, not on the command.
        boolean moving = (flags & 0x10000) == 0 && typeArg >= 1000000 || (flags & 0x20000) == 0 && dataArg >= 1000000
                || (flags & 0x40000) == 0 && fieldArg >= 1000000;
        String typeKey = (flags & 0x10000) != 0 ? s.optString(1) : typeName ? m.getS(typeArg, c) : null;
        int type = typeName ? d.typeIndex(typeKey) : m.get(typeArg, c);
        // Variable DB rows grow on valid reads/writes, as measured in WOLF 2.23.
        // Invalid types/fields still use the warning fallback.
        if (type < 0 || type >= d.rows.size()) {
            host.approximate(250, dbKind(which) + T(": tipo no encontrado ", ": type not found: ") + (typeName ? typeKey : type));
            if ((flags & 0x1000) != 0) outOfRangeRead(valueAddress, op, c);
            return;
        }
        int data = dataName ? d.dataIndex(type, (flags & 0x20000) != 0 ? s.optString(2) : m.getS(dataArg, c)) : m.get(dataArg, c);
        int field = fieldName ? d.fieldIndex(type, (flags & 0x40000) != 0 ? s.optString(3) : m.getS(fieldArg, c)) : m.get(fieldArg, c);
        // Game.exe (2.22 FUN_00460bb0) turns type/data/field into the variable address field + data*100 +
        // type*1000000 + 1100000000 in 32 bits and uses the general variable reader/writer, so a data >= 10000 or a
        // field >= 100 lands on another slot: [0][10000][0] is [1][0][0] and [0][0][100] is [0][1][0], with no row
        // growth for the raw data (measured in 2.0x/2.20/2.22/3.69; data 100000000
        // overflows the same way on write and read: db_overflow). Reads use the base of their database (1300000000
        // system, 1000000000 user), but writes always use 1100000000, so an aliased write to the system or user
        // database lands in the variable database (db_alias_other, db_alias_write; 2.22 FUN_00460bb0 adds only
        // 1100000000 on the write path).
        if (data >= 0 && field >= 0 && (data >= 10000 || field >= 100)) {
            boolean read = (flags & 0x1000) != 0;
            int base = !read || which == 0 ? 1100000000 : which == 1 ? 1300000000 : 1000000000;
            aliasedDatabase(c, flags, op, source, field + data * 100 + type * 1000000 + base, valueAddress, s);
            return;
        }
        if ((flags & 0x1000) != 0) {
            int target = valueAddress;
            Object v;
            // Manual (DB Management): numbers + -3 give "Get Type/Data/Field Name"; a name (its "Name" box checked) + -3
            // gives "Get Type/Data/Field #" (Treasure Hunter Claire CE46: field "armor1" by name, data -3 -> its index).
            if (data == -3 && field == -3) v = typeName ? (Object) type : d.typeNames.get(type);                  // "Get Type #/Name"
            else if (data == -3) v = fieldName ? (Object) field
                : field >= 0 && field < d.fieldNames.get(type).size() ? d.fieldNames.get(type).get(field) : null;  // "Get Field #/Name"
            else if (field == -3) v = dataName ? (Object) data
                : data >= 0 && data < d.dataNames.get(type).size() ? d.dataNames.get(type).get(data) : null;       // "Get Data #/Name"
            else v = data == -1 ? (Object) d.dataCount(type) : field == -1 ? (Object) d.fieldCount(type) : d.get(type, data, field);
            if (v == null) { host.approximate(250, T("Lectura fuera de rango: ", "Read out of range: ") + dbLocation(which, d, type, data, field)); outOfRangeRead(target, op, c); return; }
            if (v instanceof String) {
                if (op > 1) throw stringOperator(moving, dbLocation(which, d, type, data, field));
                m.setS(target, op == 1 ? m.getS(target, c) + v : (String) v, c);
            } else m.set(target, applyOp(op, m.get(target, c), ((Number) v).intValue()), c);
            return;
        }
        if (data == -2) { d.resetType(type); return; }             // "Reset All Data"
        if (data < 0 || field < -2 || field == -1 || field >= d.fieldCount(type) || !d.ensureData(type, data)) {
            host.approximate(250, T("Escritura fuera de rango ignorada: ", "Ignored write out of range: ") + dbLocation(which, d, type, data, field)); return;
        }
        if (field == -2) { d.resetData(type, data); return; }      // "Reset All Fields"
        if (field < 0 || field >= d.fieldCount(type)) { host.approximate(250, T("Campo fuera de rango ignorado: ", "Ignored field out of range: ") + dbLocation(which, d, type, data, field)); return; }
        for (int j = field; j <= field; j++) {
            Object cur = d.get(type, data, j);
            if (d.numeric(type, j)) {
                int value = source == 2 ? parseInt(m.expand(s.optString(0, ""), c)) : m.get(valueAddress, c);
                d.set(type, data, j, applyOp(op, cur instanceof Number ? ((Number) cur).intValue() : 0, value));
            } else {
                String value;
                if (source == 2) value = m.expand(s.optString(0, ""), c);
                else if (field == -2) value = "";
                else { int raw = valueAddress; value = m.isString(raw, c) ? m.getS(raw, c) : String.valueOf(m.get(raw, c)); }
                if (op > 1) throw stringOperator(moving, dbLocation(which, d, type, data, field));
                d.set(type, data, j, op == 1 ? cur + value : value);
            }
        }
    }

    private static Unsupported stringOperator(boolean byValues, String location) {
        String why = T("Operación numérica sobre cadena: ", "Numeric operation on a string: ") + location;
        return byValues ? new StateError(250, why) : new Unsupported(250, why);
    }

    /** 250 whose type/data/field address leaves its own slot: that address is read or written as any variable (see database). */
    private void aliasedDatabase(Memory.Ctx c, int flags, int op, int source, int address, int valueAddress, JSONArray s) throws Exception {
        Memory m = host.memory();
        boolean read = (flags & 0x1000) != 0;
        int from = read ? address : valueAddress, to = read ? valueAddress : address;
        if (m.isString(to, c)) {
            String value = !read && source == 2 ? m.expand(s.optString(0, ""), c) : m.isString(from, c) ? m.getS(from, c) : String.valueOf(m.get(from, c));
            if (op > 1) throw new Unsupported(250, T("Operación numérica sobre cadena: dirección ", "Numeric operation on a string: address ") + address);
            m.setS(to, op == 1 ? m.getS(to, c) + value : value, c);
        } else {
            int value = !read && source == 2 ? parseInt(m.expand(s.optString(0, ""), c)) : m.get(from, c);
            m.set(to, applyOp(op, m.get(to, c), value), c);
        }
    }

    /**
     * 251 DB Management, CSV (2.22 FUN_00465000). args: type, first data, unused, flags, number of data; strings: file,
     * type name, data name. flags as in 250: bits 8-9 database, 0x10000 / 0x20000 type / data by name, bits 12-15
     * direction: 1 = database -> file (FUN_004b62b0 / FUN_004b6440), 0 = file -> database (FUN_004b6080).
     * The file written: a line with every field name as "name", then one line per data with number, for a numeric
     * field and "text", for a string field (no escaping), each line ended by CR LF. The number of data is limited to
     * those that exist from the first one.
     */
    private void csv(Frame f, JSONArray a, JSONArray s) throws Exception {
        Memory m = host.memory();
        Memory.Ctx c = f.ctx;
        int flags = a.getInt(3), direction = (flags >> 12) & 15, which = (flags >> 8) & 15;
        if (which > 2) { host.approximate(251, T("Base de datos desconocida: ", "Unknown database: ") + which); return; } // Game.exe shows an error and returns
        Memory.Database d = m.db[which == 0 ? 1 : which == 1 ? 2 : 0];
        int type = m.get(a.getInt(0), c), data = m.get(a.getInt(1), c);
        if ((flags & 0xf0000) != 0 && s.length() > 3) {
            if ((flags & 0x10000) != 0) {
                type = d.typeIndex(s.optString(1));
                if (type < 0) { host.approximate(251, T("Tipo no encontrado: ", "Type not found: ") + s.optString(1)); return; }
            }
            if ((flags & 0x20000) != 0) {
                data = d.dataIndex(type, s.optString(2));
                if (data < 0) { host.approximate(251, T("Dato no encontrado: ", "Data not found: ") + s.optString(2)); return; }
            }
        }
        int count = m.get(a.getInt(4), c);
        if (count <= 0) return;
        if (type < 0 || type >= d.rows.size() || data < 0) { host.approximate(251, T("Tipo o dato fuera de rango: ", "Type or data out of range: ") + type + ", " + data); return; }
        String file = m.expand(s.optString(0, ""), c);
        if (direction == 1) {
            // 2.20 / 2.22: min(count, data that exist from the first one); 2.0x: all of them (measured, csv_export).
            count = host.csvExportIgnoresCount() ? d.dataCount(type) - data : Math.min(count, d.dataCount(type) - data);
            StringBuilder out = new StringBuilder(host.csvByteOrderMark() ? "\uFEFF" : "");
            int fields = d.fieldCount(type);
            for (int i = 0; i < fields; i++) out.append('"').append(i < d.fieldNames.get(type).size() ? d.fieldNames.get(type).get(i) : "").append("\",");
            out.append("\r\n");
            for (int row = data; row < data + count; row++) {
                for (int i = 0; i < fields; i++) {
                    Object v = d.get(type, row, i);
                    if (d.numeric(type, i)) out.append(v instanceof Number ? ((Number) v).intValue() : 0).append(',');
                    else out.append('"').append(v == null ? "" : v).append("\",");
                }
                out.append("\r\n");
            }
            host.exportFile(file, out.toString());
        } else if (direction == 0) throw new Unsupported(251, T("Leer un CSV a la base de datos aún no está especificado (FUN_004b6080)", "Reading a CSV into the database is not specified yet (FUN_004b6080)"));
    }

    /** An out-of-range database read yields 0 (or "" for a string target), combined with the operator. */
    private void outOfRangeRead(int target, int op, Memory.Ctx c) {
        Memory m = host.memory();
        if (m.isString(target, c)) { if (op == 0) m.setS(target, "", c); }
        else m.set(target, applyOp(op, m.get(target, c), 0), c);
    }

    /**
     * 252 Variable DB entries (3.69 FUN_00a03550; editor 3.739 texts "insert new data before the given data number",
     * "take out data including the given number", two sorts). args: type, data, -, flags, count; flags 0x10000/0x20000
     * type/data by name (strings[1]/[2]), bits 12-15 mode. Only the variable DB is accepted (bits 8-11 = 0).
     */
    /**
     * 252 Insert/remove/copy/sort data of the variable database. Modes measured on GamePro 3.717:
     * 0 insert args[4] entries before args[1]; 1 remove args[4] entries from args[1]; 2 copy entry args[4] onto
     * args[1] (args[2] unused; a source past the end stops the PC player with an error); 3 sort args[4] entries
     * from args[1] by field args[2], 0x100000 descending (0x1000000 changes nothing here).
     */
    private void dataRows(Frame f, JSONArray a, JSONArray s) throws Exception {
        Memory m = host.memory();
        int flags = a.getInt(3), mode = (flags >> 12) & 15;
        if (((flags >> 8) & 15) != 0) throw new Unsupported(252, T("Solo la BD variable admite filas: 0x", "Only the variable database supports rows: 0x") + Integer.toHexString(flags));
        if (mode > 3 || (flags & ~0x11F7000) != 0) throw new Unsupported(252, T("Operación de filas 0x", "Row operation 0x") + Integer.toHexString(flags));
        Memory.Database d = m.db[1];
        int type = (flags & 0x10000) != 0 ? d.typeIndex(s.optString(1)) : m.get(a.getInt(0), f.ctx);
        int data = (flags & 0x20000) != 0 ? d.dataIndex(type, s.optString(2)) : m.get(a.getInt(1), f.ctx);
        int count = m.get(a.optInt(4), f.ctx);
        if (type < 0 || type >= d.rows.size() || data < 0) { host.approximate(252, T("BD variable: tipo o dato no válido ", "Variable database: invalid type or data ") + type + "/" + data); return; }
        if (mode == 0) d.insertData(type, data, count);
        else if (mode == 1) d.removeData(type, data, count);
        else if (mode == 2) {
            if (count < 0 || count >= d.dataCount(type) || !d.ensureData(type, data)) { host.approximate(252, T("Copia de datos fuera de rango: ", "Data copy out of range: ") + count + " → " + data); return; }
            d.copyData(type, data, count);
        } else {
            int field = (flags & 0x40000) != 0 ? d.fieldIndex(type, s.optString(3)) : m.get(a.getInt(2), f.ctx);
            if (field < 0 || field >= d.fieldCount(type)) { host.approximate(252, T("Orden por campo inexistente ", "Sort by a field that does not exist: ") + field); return; }
            d.sortData(type, data, count, field, (flags & 0x100000) != 0);
        }
    }

    /** XY array of a 255/257 command: by name (0x10000, strings[1]) or by number (args[0]); null when absent and not created. */
    private Memory.XyArray xy(Frame f, JSONArray a, JSONArray s, int flags, boolean create) throws Exception {
        Memory m = host.memory();
        if ((flags & 0x10000) != 0) {
            String name = m.expand(s == null ? "" : s.optString(1, ""), f.ctx);
            Memory.XyArray xy = m.xyNamed.get(name);
            if (xy == null && create) m.xyNamed.put(name, xy = new Memory.XyArray());
            return xy;
        }
        int number = m.get(a.getInt(0), f.ctx);
        Memory.XyArray xy = m.xyNumbered.get(number);
        if (xy == null && create) m.xyNumbered.put(number, xy = new Memory.XyArray());
        return xy;
    }

    /**
     * 255 XY array read/write (WOLF 3.5+): the layout of 250 with database 3 (0x300); X = args[1], Y = args[2].
     * Measured on GamePro 3.717 (xy): X -1 reads the width, Y -1 the
     * height (longest column); writing X -2 deletes the array, Y -2 empties column X; Y 10000 and up moves on to the
     * next column; missing cells read 0.
     */
    private void xyArray(Frame f, JSONArray a, JSONArray s) throws Exception {
        Memory m = host.memory();
        Memory.Ctx c = f.ctx;
        int flags = a.getInt(3), source = flags & 14, op = (flags >> 4) & 15;
        if ((flags & 0xF00) != 0x300 || (flags & ~0x113FF) != 0 || op > 7)
            throw new Unsupported(255, T("Operación de matriz XY 0x", "XY array operation 0x") + Integer.toHexString(flags));
        if ((flags & 0x10000) != 0 && m.expand(s == null ? "" : s.optString(1, ""), c).endsWith("<S>")) {
            host.approximate(255, T("Nombre de matriz XY reservado (<S>)", "Reserved XY array name (<S>)")); return;
        }
        int valueAddress = (flags & 1) != 0 ? m.get(a.optInt(4), c) : a.optInt(4);
        int x = m.get(a.getInt(1), c), y = m.get(a.getInt(2), c);
        boolean read = (flags & 0x1000) != 0;
        if (read) {
            Memory.XyArray xy = xy(f, a, s, flags, false);
            int v;
            if (x == -1) v = xy == null ? 0 : xy.width();
            else if (y == -1) v = xy == null ? 0 : xy.height();
            else {
                if (y >= 10000) { x += y / 10000; y %= 10000; }
                if (x < 0 || y < 0 || x >= 10000) { host.approximate(255, T("Lectura XY fuera de rango [", "XY read out of range [") + x + "," + y + "]"); outOfRangeRead(valueAddress, op, c); return; }
                v = xy == null ? 0 : xy.get(x, y);
            }
            m.set(valueAddress, applyOp(op, m.get(valueAddress, c), v), c);
            return;
        }
        if (x == -2) { if ((flags & 0x10000) != 0) m.xyNamed.remove(m.expand(s.optString(1, ""), c)); else m.xyNumbered.remove(m.get(a.getInt(0), c)); return; }
        if (y == -2) { Memory.XyArray xy = xy(f, a, s, flags, false); if (xy != null) xy.clearColumn(x); return; }
        if (y >= 10000) { x += y / 10000; y %= 10000; }
        if (x < 0 || y < 0 || x >= 10000) { host.approximate(255, T("Escritura XY fuera de rango ignorada [", "Ignored XY write out of range [") + x + "," + y + "]"); return; }
        int value = source == 2 ? parseInt(m.expand(s.optString(0, ""), c)) : m.get(valueAddress, c);
        Memory.XyArray xy = xy(f, a, s, flags, true);
        xy.set(x, y, applyOp(op, xy.get(x, y), value));
    }

    /**
     * 257 XY array columns (the modes of 252 on column X = args[1], count args[4]): 0 insert, 1 remove, 2 copy column
     * args[4] onto args[1], 3 sort columns by row args[2] (0x100000 descending). With 0x1000000 the sort orders the
     * values of column args[1] from row args[2]. Measured on GamePro 3.717.
     */
    private void xyRows(Frame f, JSONArray a, JSONArray s) throws Exception {
        Memory m = host.memory();
        int flags = a.getInt(3), mode = (flags >> 12) & 15;
        if ((flags & 0xF00) != 0x300 || (flags & ~0x1113300) != 0 || (flags & 0x1000000) != 0 && mode != 3)
            throw new Unsupported(257, T("Operación de columnas XY 0x", "XY column operation 0x") + Integer.toHexString(flags));
        int x = m.get(a.getInt(1), f.ctx), count = m.get(a.optInt(4), f.ctx);
        Memory.XyArray xy = xy(f, a, s, flags, true);
        boolean descending = (flags & 0x100000) != 0;
        if (mode == 0) xy.insert(x, count);
        else if (mode == 1) xy.remove(x, count);
        else if (mode == 2) {
            if (count < 0 || count >= xy.width()) host.approximate(257, T("Copia de columna XY inexistente ", "Copy of an XY column that does not exist: ") + count);
            if (x >= 0 && x < 10000) xy.copy(x, count);
        } else if ((flags & 0x1000000) != 0) xy.sortColumn(x, m.get(a.getInt(2), f.ctx), count, descending);
        else xy.sortColumns(x, count, m.get(a.getInt(2), f.ctx), descending);
    }

    /**
     * 1000 Pro functions (manual 04ev_pro_command). Sub-command numbers from the GamePro 3.738 dispatcher
     * (FUN_00a398b0): 0 JPG screenshot, 1 make folder, 2 copy file, 3 delete file, 4 PNG screenshot, 5 halt (ms),
     * 6 restart with arguments, 7/8 .wolfx keys, 9 pad vibration.
     */
    private void proCommand(Frame f, JSONArray a, JSONArray s) throws Exception {
        Memory m = host.memory();
        int sub = a.getInt(0);
        String path = m.expand(s == null ? "" : s.optString(0, ""), f.ctx), other = m.expand(s == null ? "" : s.optString(1, ""), f.ctx);
        switch (sub) {
            case 0: case 4: host.screenshot(path, sub == 4); break;
            case 1: case 2: case 3: host.fileCommand(sub, path, other); break;
            case 5: host.haltMillis(m.get(a.optInt(1), f.ctx)); break;
            case 6: stack.clear(); host.approximate(1000, T("Reinicio con argumentos como vuelta al título", "Restart with arguments done as a return to the title")); host.returnToTitle(); break;
            case 7: case 8: host.approximate(1000, T("Claves de archivos .wolfx sin efecto", ".wolfx file keys have no effect")); break;
            case 9: host.vibrate(m.get(a.optInt(1), f.ctx), m.get(a.optInt(2), f.ctx)); break;
            default: throw new Unsupported(1000, T("Función Pro ", "Pro function ") + sub);
        }
    }

    /**
     * 124 Set Variable+ (layout: wolfrpg-map-parser set_variable_plus.hexpat). flags byte 0 options: 0x1 bound result
     * to ±999999, 0x10 target is "Use Variable[X]", 0x20 precise position; byte 1: bits 8-11 assignment operator
     * (0-8 as 121), bits 12-15 kind: 1 Character (args[2] who, args[3] item), 2 Position (byte 2 item 0-11, see TileRules.positionTile; args[2] X,
     * args[3] Y), 3 Other (args[2] item), 4 Picture (args[2] number, args[3] item).
     */
    private void variableEx(Frame f, JSONArray a) throws Exception {
        Memory m = host.memory();
        int target = a.getInt(0), flags = a.getInt(1), kind = (flags >> 12) & 15, op = (flags >> 8) & 15, value;
        // 0x40: values after effects (WOLF 3.704). On pictures it changes them (measured); on Character
        // Position and Other it gave the same values as without it on GamePro 3.717 with no character effects (bit40).
        int effects = flags & 0x40;
        flags &= ~effects;
        if ((flags & 0xCE) != 0 || op > 8 || kind != 2 && (flags >> 16) != 0 || kind == 2 && (flags >> 24) != 0) throw new Unsupported(124, T("Operación de variable extendida 0x", "Extended variable operation 0x") + Integer.toHexString(flags));
        if (kind == 1 && a.length() > 3) {
            int who = a.getInt(2), item = m.get(a.getInt(3), f.ctx);
            int id = who == -2 ? -2 : who == -1 ? f.ctx.eventId : m.get(who, f.ctx);
            value = host.characterInfo(id, item);
        } else if (kind == 2 && a.length() > 3 && ((flags >> 16) & 0x80) != 0) // screen coordinates (WOLF 3.50+)
            value = host.screenPositionInfo(m.get(a.getInt(2), f.ctx), m.get(a.getInt(3), f.ctx), (flags >> 16) & 0x7F);
        else if (kind == 2 && a.length() > 3 && ((flags >> 16) & 0xFF) <= 11) // items 0-11 measured (TileRules.positionTile)
            value = host.positionInfo(m.get(a.getInt(2), f.ctx), m.get(a.getInt(3), f.ctx), (flags >> 16) & 0xFF, (flags & 0x20) != 0);
        else if (kind == 3 && a.length() > 2) value = host.otherInfo(m.get(a.getInt(2), f.ctx), f.ctx);
        else if (kind == 4 && a.length() > 3) value = host.pictureInfo(m.get(a.getInt(2), f.ctx), m.get(a.getInt(3), f.ctx), effects != 0);
        else throw new Unsupported(124, T("Operación de variable extendida 0x", "Extended variable operation 0x") + Integer.toHexString(flags));
        if ((flags & 0x10) != 0) target = m.get(target, f.ctx);
        // As 121: + - * in 64 bits clamped to +-2e9 (FUN_004873b0), / and % by 0 divide by 1 (2.22 FUN_00458580).
        int result = applyOpClamped(op, m.get(target, f.ctx), value);
        if ((flags & 1) != 0) result = Math.max(-999999, Math.min(999999, result));
        m.set(target, result, f.ctx);
    }

    /**
     * Save data number of 220/221/222 (manual, Save/Load): a number n names "Save/SaveData0n.sav" (two digits);
     * a string variable gives the file name itself (e.g. "Save/System.sav").
     */
    private String saveName(int arg, Memory.Ctx ctx) {
        Memory m = host.memory();
        if (m.isString(arg, ctx)) return m.getS(arg, ctx);
        return String.format(java.util.Locale.ROOT, "Save/SaveData%02d.sav", m.get(arg, ctx));
    }

    /** 221 reads one variable from a save file, 222 writes one. args: variable, file name variable, address, mode (0 only). */
    // 221/222 often copy whole databases one cell at a time. Reuse a snapshot only inside
    // one synchronous run, through pure control flow, arithmetic and DB operations. Any
    // other command (including full save/load and file queries) sees the committed file.
    private java.io.File partialFile;
    private String partialName;
    private JSONObject partialSnapshot;
    private boolean partialDirty;

    private static boolean keepsPartialSave(int code) {
        switch (code) {
            case 0: case 99: case 103: case 111: case 112: case 121:
            case 170: case 171: case 172: case 176: case 179: case 212: case 213:
            case 221: case 222: case 250: case 401: case 402: case 420: case 421:
            case 498: case 499: return true;
            default: return false;
        }
    }

    private void flushPartialSave() throws java.io.IOException {
        if (partialFile == null) return;
        try {
            if (!partialDirty || discardSaves) return;
            java.nio.file.Path target = partialFile.toPath();
            java.nio.file.Files.createDirectories(target.getParent());
            java.nio.file.Path tmp = java.nio.file.Files.createTempFile(target.getParent(), "wolf-", ".tmp");
            try {
                java.nio.file.Files.write(tmp, partialSnapshot.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                java.nio.file.Files.move(tmp, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                host.savesChanged();
            } finally { java.nio.file.Files.deleteIfExists(tmp); }
        } finally {
            partialFile = null;
            partialName = null;
            partialSnapshot = null;
            partialDirty = false;
        }
    }

    private void saveVariable(Frame f, int code, JSONArray a) throws Exception {
        Memory m = host.memory();
        int mode = a.optInt(3);
        if (mode != 0 && mode != 1) throw new Unsupported(code, T("Variante de archivo de guardado ", "Save file variant ") + mode);
        String name = saveName(a.getInt(1), f.ctx);
        if (partialFile == null || !name.equals(partialName)) {
            flushPartialSave();
            java.io.File file = host.saveFile(name);
            partialSnapshot = null;
            if (file.exists()) try { partialSnapshot = host.readSave(file); }
            catch (PcSave.Unreadable e) { host.approximate(code, file.getName() + ": " + e.getMessage()); } // the game sees no such save
            partialFile = file;
            partialName = name;
        }
        // mode 1: the address field is a variable holding the address ("Use Variable[X]")
        int variable = a.getInt(0), address = mode == 1 ? m.get(a.getInt(2), f.ctx) : a.getInt(2);
        JSONObject snap = partialSnapshot;
        if (TRACE != null) TRACE.accept("SAVE " + code + " " + partialFile.getName() + (snap == null ? " (no existe)" : "") + " addr " + address + " @ " + f.origin + ":" + (f.pc - 1));
        // Sys24 is the result of reading a save, not an ordinary stored variable.
        if (code == 221 && address == 9000024) {
            m.set(variable, snap != null ? 1 : 0, f.ctx);
            return;
        }
        boolean string = m.isString(address, f.ctx);
        long key = string ? m.stringKey(address, f.ctx) : m.numberKey(address, f.ctx);
        if (key < 0 && address >= 1100000000 && address < 1200000000) {
            // Variable DB value inside a full save (11AABBBBCC): saves store the variable DB as cdb[type][data][field].
            int off = address - 1100000000, type = off / 1000000, data = (off % 1000000) / 100, field = off % 100;
            JSONArray cdb = snap == null ? null : snap.optJSONArray("cdb");
            JSONArray row = cdb == null ? null : cdb.optJSONArray(type) == null ? null : cdb.optJSONArray(type).optJSONArray(data);
            if (code == 221) {
                Object v = row == null || row.isNull(field) ? null : row.opt(field);
                if (m.isString(variable, f.ctx)) m.setS(variable, v == null ? "" : String.valueOf(v), f.ctx);
                else m.set(variable, v instanceof Number ? ((Number) v).intValue() : 0, f.ctx);
                return;
            }
            // Writing creates what the save lacks (a file made only by 222 writes has no variable DB part yet).
            if (snap == null) snap = new JSONObject().put("numbers", new JSONObject()).put("strings", new JSONObject());
            if (cdb == null) { cdb = new JSONArray(); snap.put("cdb", cdb); }
            while (cdb.length() <= type) cdb.put(new JSONArray());
            JSONArray rows = cdb.getJSONArray(type);
            while (rows.length() <= data) rows.put(new JSONArray());
            row = rows.getJSONArray(data);
            Object current = row.opt(field);
            boolean text = current instanceof String || current == null && m.isString(variable, f.ctx);
            row.put(field, text ? (Object) m.getS(variable, f.ctx) : (Object) m.get(variable, f.ctx));
            partialSnapshot = snap;
            partialDirty = true;
            return;
        }
        // With "Use Variable" (mode 1) the address comes from a variable, so it is only known during play.
        if (key < 0 && mode == 1) throw new StateError(code, T("Dirección leída de variable no guardable: ", "Address read from a variable cannot be saved: ") + address);
        if (key < 0) throw new Unsupported(code, T("Dirección no guardable ", "Address that cannot be saved: ") + address);
        if (code == 221) {
            JSONObject section = snap == null ? null : snap.optJSONObject(string ? "strings" : "numbers");
            if (m.isString(variable, f.ctx)) m.setS(variable, section == null ? "" : section.optString(String.valueOf(key), ""), f.ctx);
            else m.set(variable, section == null ? 0 : section.optInt(String.valueOf(key), 0), f.ctx);
            return;
        }
        if (snap == null) snap = new JSONObject().put("numbers", new JSONObject()).put("strings", new JSONObject());
        if (string) snap.getJSONObject("strings").put(String.valueOf(key), m.getS(variable, f.ctx));
        else snap.getJSONObject("numbers").put(String.valueOf(key), m.get(variable, f.ctx));
        partialSnapshot = snap;
        partialDirty = true;
    }

    /**
     * 122 regular expressions (WOLF 3, manual 04ev_string), measured on GamePro 3.717:
     * 0x40400 replaces every match of strings[0] with strings[1] ($1.. groups; empty matches are skipped: "a*" on
     * "aaa" gives "-"); 0x40500 keeps the first group of every match, joined by CRLF; 0x40600 only the first one;
     * nothing found gives "". Case matters. In the expression only text inside <<...>> has its special codes expanded,
     * and the markers go (<<<<.*>>>> is the expression <<.*>>).
     */
    private void regexString(Frame f, JSONArray a, JSONArray s, int flags) throws Exception {
        Memory m = host.memory();
        int dest = (flags & 0x10) != 0 ? m.get(a.getInt(0), f.ctx) : a.getInt(0);
        String text = m.getS(dest, f.ctx), source = s.optString(0, "");
        StringBuilder rx = new StringBuilder();
        for (int i = 0; i < source.length(); ) {
            int open = source.indexOf("<<", i), close = open < 0 ? -1 : source.indexOf(">>", open + 2);
            if (open < 0 || close < 0) { rx.append(source, i, source.length()); break; }
            rx.append(source, i, open).append(m.expand(source.substring(open + 2, close), f.ctx));
            i = close + 2;
        }
        java.util.regex.Matcher matcher;
        try { matcher = java.util.regex.Pattern.compile(rx.toString()).matcher(text); }
        catch (java.util.regex.PatternSyntaxException e) { host.approximate(122, T("Expresión regular no válida: ", "Invalid regular expression: ") + rx); return; }
        StringBuilder out = new StringBuilder();
        int last = 0;
        boolean first = true;
        String replacement = m.expand(s.optString(1, ""), f.ctx);
        while (matcher.find()) {
            if (matcher.end() == matcher.start()) continue;
            if ((flags & ~0x10) == 0x40400) {
                out.append(text, last, matcher.start());
                for (int i = 0; i < replacement.length(); i++) {
                    char ch = replacement.charAt(i);
                    if (ch == '$' && i + 1 < replacement.length() && Character.isDigit(replacement.charAt(i + 1)) && replacement.charAt(i + 1) - '0' <= matcher.groupCount()) {
                        String g = matcher.group(replacement.charAt(++i) - '0'); if (g != null) out.append(g);
                    } else if (ch == '$' && i + 1 < replacement.length() && replacement.charAt(i + 1) == '&') { out.append(matcher.group()); i++; }
                    else out.append(ch);
                }
                last = matcher.end();
            } else {
                String g = matcher.groupCount() >= 1 ? matcher.group(1) : matcher.group();
                if (!first) out.append("\r\n");
                out.append(g == null ? "" : g);
                first = false;
                if ((flags & ~0x10) == 0x40600) break;
            }
        }
        if ((flags & ~0x10) == 0x40400) out.append(text.substring(last));
        m.setS(dest, out.toString(), f.ctx);
    }

    private static int parseInt(String s) { try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return 0; } }

    /**
     * 122 Set String (manual: Event Command "Set String"). args: left, flags, right[, max length].
     * flags bits 0-3 right side: 0 manual entry (strings[0], special codes expanded), 1 string variable,
     * 2 variable at load position (the variable holds the string variable's address), 3 keyboard input
     * (args[2] max characters; 0x1000 allow cancel, 0x2000 start with the current text).
     * 0x10: left side given by a number variable holding its address.
     * bits 8-11 assignment: 0 =, 1 +=, 2 copy first line, 3 cut first line, 4 cut first character, 5 load file,
     * 6 export to file, 7 file list of folder, 8 remove instances, 9 replace strings[0] with strings[1],
     * 10 cut left up to strings[0], 11 cut left after strings[0] ("<<NotFound>>" when absent).
     * 0x40000 (WOLF 3 extension, not in the 2.24 manual) is rejected explicitly.
     */
    private void string(Frame f, JSONArray a, JSONArray s) throws Exception {
        Memory m = host.memory();
        int flags = a.getInt(1), source = flags & 15, op = (flags >> 8) & 15;
        if (flags == 0x40200 || flags == 0x40210) {
            // WOLF 3.6 "Execute Special Code" (Sample Game: see the manual's "Set String" page): <<CODE>>argument.
            int dest = (flags & 0x10) != 0 ? m.get(a.getInt(0), f.ctx) : a.getInt(0);
            String result = host.specialCode(m.expand(s.optString(0, ""), f.ctx));
            if (result != null) m.setS(dest, result, f.ctx);
            return;
        }
        if ((flags & ~0x10) == 0x40301) {
            // WOLF 3 "cut up to the given text" (editor 3.739: "[...text] まで切り出します、なければ<<NotFound>>"): the
            // left side takes the right variable's text before strings[1]; the right variable keeps what follows it.
            // Absent (or empty delimiter, or empty right text): <<NotFound>>, right unchanged. Measured on GamePro 3.717
            // (cut40301). Massage's text reader (common 27) stops on it.
            int dest = (flags & 0x10) != 0 ? m.get(a.getInt(0), f.ctx) : a.getInt(0), from = a.getInt(2);
            String text = m.getS(from, f.ctx), delimiter = m.expand(s.optString(1, ""), f.ctx);
            int at = delimiter.isEmpty() ? -1 : text.indexOf(delimiter);
            if (at < 0) { m.setS(dest, "<<NotFound>>", f.ctx); return; }
            m.setS(dest, text.substring(0, at), f.ctx);
            m.setS(from, text.substring(at + delimiter.length()), f.ctx);
            return;
        }
        int regexOp = flags & ~0x10;
        if (regexOp == 0x40400 || regexOp == 0x40500 || regexOp == 0x40600) { regexString(f, a, s, flags); return; }
        boolean stripCodes = (flags & 0x40000) != 0 && op == 0;
        if ((flags & ~(stripCodes ? 0x43F13 : 0x3F13)) != 0 || source > 3)
            throw new Unsupported(122, T("Variante de Set String no documentada en el manual 2.24: 0x", "Set String variant not documented in the 2.24 manual: 0x") + Integer.toHexString(flags));
        int dest = (flags & 0x10) != 0 ? m.get(a.getInt(0), f.ctx) : a.getInt(0);
        String left = m.getS(dest, f.ctx);
        if (source == 3) {
            if (!host.keyboard(this, (flags & 0x2000) != 0 ? left : "", Math.max(1, a.optInt(2, 30)), (flags & 0x1000) != 0)) { f.pc--; waitFrames = 1; return; }
            textDest = dest; textCtx = f.ctx; blocked = true;
            return;
        }
        switch (op) {
            // Manual entry strings take special codes (\cself[], \v[]...) expanded when the command runs: Yukino's NPC
            // talk replaces "/b" with "\cself[6]:" to insert the speaker name (shown as ":" when left unexpanded).
            case 8: m.setS(dest, left.replace(m.expand(s.optString(0, ""), f.ctx), ""), f.ctx); return;
            case 9: m.setS(dest, left.replace(m.expand(s.optString(0, ""), f.ctx), m.expand(s.optString(1, ""), f.ctx)), f.ctx); return;
            case 10: case 11: {
                String mark = m.expand(s.optString(0, ""), f.ctx);
                int at = sliceDelimiter(left, mark, m.get(9000115, f.ctx) >= 300);
                String part = at < 0 ? "<<NotFound>>" : op == 10 ? left.substring(0, at) : left.substring(at + mark.length());
                m.setS(dest, part.replace("\\\\", "\\"), f.ctx);
                return;
            }
            default: break;
        }
        int rightAddress = source == 1 ? a.getInt(2) : source == 2 ? m.get(a.getInt(2), f.ctx) : -1;
        String right = source == 0 ? m.expand(s.optString(0, ""), f.ctx) : m.getS(rightAddress, f.ctx);
        if (stripCodes) right = stripStringCodes(m.expand(right, f.ctx));
        switch (op) {
            case 0: m.setS(dest, right, f.ctx); break;
            case 1: m.setS(dest, left + right, f.ctx); break;
            case 2: m.setS(dest, firstLine(right), f.ctx); break;
            case 3: case 4: {
                String piece = op == 3 ? firstLine(right) : firstCharacter(right);
                String rest;
                if (op == 3) { int nl = right.indexOf('\n'); rest = nl < 0 ? "" : right.substring(nl + 1); }
                else rest = right.substring(piece.length());
                m.setS(dest, piece, f.ctx);
                if (rightAddress >= 0) m.setS(rightAddress, rest, f.ctx);
                break;
            }
            case 5: {
                // WOLF 3 (GamePro 3.717, measured twice): a name starting with "<<" runs the
                // special code, as Set String's special-code entry does; a missing file reads "<NoFile>".
                // WOLF 2 is not measured: it keeps "" for a missing file.
                boolean modern = m.get(9000115, f.ctx) >= 300;
                if (modern && right.startsWith("<<")) { String r = host.specialCode(right); if (r != null) m.setS(dest, r, f.ctx); break; }
                String text = host.gameFile(right);
                // WOLF 3 drops every CR while reading (GamePro 3.717 and 3.739, 2026-12-14: "a\r\nb" -> "a\nb",
                // "a\rb" -> "ab"). Aika's translator (common 3) looks for "[JP]\n<event text>\n" in CRLF files:
                // with the CRs kept nothing matched and every message stayed in Japanese.
                if (text != null && modern) text = text.replace("\r", "");
                m.setS(dest, text != null ? text : modern ? "<NoFile>" : "", f.ctx);
                break;
            }
            // WOLF 3 writes each "\n" as "\r\n" (same measurement: a file read as "a\nb" was written "a\r\nb").
            case 6: host.exportFile(right, m.get(9000115, f.ctx) >= 300 ? left.replace("\r\n", "\n").replace("\n", "\r\n") : left); break;
            case 7: m.setS(dest, host.folderList(right), f.ctx); break;
            default: throw new Unsupported(122, T("Operación de cadena ", "String operation ") + op);
        }
    }

    /** WOLF 3 Set String: remove display codes, keeping the base text of ruby (official 04ev_string). */
    // 122 A00/B00: display instructions are indivisible in the player's string.
    // A ']' inside \mx[20] must not terminate the next user-defined [tag].
    // Measured on 2.22, 3.691, GamePro 3.717 and 3.739.
    static int sliceDelimiter(String text, String mark, boolean modern) {
        if (mark.isEmpty()) return -1;
        int at = text.indexOf(mark);
        if (at < 0) return -1;
        java.util.regex.Matcher code = null;
        for (int i = 0; i <= at;) {
            int slash = text.indexOf('\\', i);
            if (slash < 0 || slash > at + mark.length() - 1) break;
            if (text.startsWith("\\\\", slash)) { i = slash + 2; continue; }
            if (code == null) code = WolfUi.CODE.matcher(text);
            code.region(slash, text.length());
            if (!code.lookingAt() || !sliceInstruction(code.group(1), modern)) {
                i = slash + 1;
                continue;
            }
            i = code.end();
            if (i <= at || slash >= at && i <= at + mark.length()) continue;
            at = text.indexOf(mark, i);
        }
        return at;
    }

    private static boolean sliceInstruction(String code, boolean modern) {
        switch (code) {
            case "f": case "m": case "c": case "-": case "mx": case "my": case "ax": case "ay":
            case "sp": case "space": case "i": case "font": return true;
            case "cE": case "wE": case "cS": case "cR": case "fR": case "bx": case "isize": case "iS":
                return modern;
            default: return false;
        }
    }

    static String stripStringCodes(String text) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length();) {
            if (text.charAt(i) != '\\') { out.append(text.charAt(i++)); continue; }
            if (i + 1 < text.length() && text.charAt(i + 1) == '\\') {
                out.append('\\'); i += 2; continue;
            }
            java.util.regex.Matcher code = WolfUi.CODE.matcher(text);
            code.region(i, text.length());
            if (code.lookingAt()) {
                if (code.group(1).equals("r")) {
                    String ruby = code.group(2);
                    int comma = ruby.indexOf(',');
                    out.append(comma < 0 ? ruby : ruby.substring(0, comma));
                }
                i = code.end();
            } else if (text.startsWith("\\A+", i) || text.startsWith("\\A-", i)) i += 3;
            else i = Math.min(text.length(), i + 2);
        }
        return out.toString();
    }

    private static String firstLine(String text) {
        int nl = text.indexOf('\n');
        String line = nl < 0 ? text : text.substring(0, nl);
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }

    /** First character; a special code counts as one ("\c[1]", "\\A+"), "\r[" codes only up to the bracket (manual). */
    private static String firstCharacter(String text) {
        if (text.isEmpty()) return "";
        if (text.charAt(0) == '\\' && text.length() > 1) {
            if (text.startsWith("\\r[")) return "\\r[";
            if (text.length() > 2 && text.charAt(1) == 'A' && (text.charAt(2) == '+' || text.charAt(2) == '-')) return text.substring(0, 3);
            java.util.regex.Matcher code = WolfUi.CODE.matcher(text);
            if (code.lookingAt()) return code.group();
            return text.substring(0, 2);
        }
        return text.substring(0, Character.charCount(text.codePointAt(0)));
    }

    int textDest = -1;
    Memory.Ctx textCtx;

    /** Keyboard input finished (null when cancelled: the variable becomes empty). */
    void provideText(String text) {
        if (textDest >= 0) host.memory().setS(textDest, text == null ? "" : text, textCtx);
        textDest = -1;
        blocked = false;
    }

    private void call(Frame f, int code, JSONArray a, JSONArray s, int literalOffset) throws Exception {
        Memory m = host.memory();
        int id = a.getInt(0);
        if (id >= 1000000) id = m.get(id, f.ctx);
        // 600100+k: common event relative to the running one (this + k), used by the base system ("Start Menu" = 126+1).
        if (id >= 600000 && id < 700000) {
            if (f.ctx.ceId < 0) {
                String why = T("Llamada relativa fuera de un evento común: ", "Relative call outside a common event: ") + id;
                throw a.getInt(0) >= 1000000 ? new StateError(code, why) : new Unsupported(code, why);
            }
            // Relative to the running common event and clamped to 0..count-1 (Game.exe 2.22 FUN_0045d6b0).
            int target = Math.max(0, f.ctx.ceId + (id - 600100)), count = host.commonEventCount();
            id = 500000 + (count > 0 ? Math.min(target, count - 1) : target);
        }
        if (id >= 500000 && id < 600000) {
            if (code == 211) { host.reserve(id - 500000); return; }
            // Game.exe ignores a call to a common event that does not exist and one past 500 nested calls
            // (2.22 FUN_0045d6b0: "id % 500000 < count", "level < 0x1f5").
            if (host.commonEvent(id - 500000) == null || stack.size() > CALL_LEVELS) {
                if (TRACE != null) TRACE.accept("CALL ignorada " + id + " @ " + f.origin + ":" + (f.pc - 1));
                return;
            }
            callCommon(f, id - 500000, a, 1, s, literalOffset);
            return;
        }
        if (code == 210 && id >= -1 && id < 500000) {
            if (id == -1) id = f.ctx.eventId; // -1: this event (2.22 FUN_0045d6b0)
            // Missing event or page: ignored (the PC player only reports it in debug mode).
            // WOLF 3 (GamePro 3.717, 3.738 and 3.739; and call_page_var): the page is
            // valueOrVariable(a[1] + 1) - 1. A literal 0..999998 is the 0-based page (a missing one is ignored) and a
            // negative result runs the active page. An address reads the NEXT variable as a 1-based page: Aika's
            // gallery (common 1294) sets CSelf41 = 3 and passes CSelf40's address to run page 3 of every event.
            int pageArg = a.optInt(1, 0);
            int pageNumber = m.get(9000115, f.ctx) >= 300 ? m.get(pageArg + 1, f.ctx) - 1 : m.get(pageArg, f.ctx);
            JSONArray page = host.mapEventPage(id, pageNumber);
            if (page == null || stack.size() > CALL_LEVELS) {
                if (TRACE != null) TRACE.accept("CALL ignorada evento " + id + " @ " + f.origin + ":" + (f.pc - 1));
                return;
            }
            push(new Frame(page, new Memory.Ctx(f.ctx.mapId, id, -1), "Evento de mapa " + id));
            return;
        }
        throw new StateError(code, T("Destino de llamada no admitido: ", "Unsupported call target: ") + id);
    }

    /** Common call: args[start] is the parameter status, then numbers, string sources and the return address. */
    private void callCommon(Frame f, int ceId, JSONArray a, int start, JSONArray s, int literalOffset) throws Exception {
        Memory m = host.memory();
        JSONObject ce = host.commonEvent(ceId);
        if (ce == null) throw new StateError(210, T("Evento común inexistente: ", "Common event does not exist: ") + ceId);
        int status = a.optInt(start, 0), numbers = status & 15, strings = (status >> 4) & 15;
        boolean returns = ((status >> 24) & 1) != 0;
        if (numbers > 5 || strings > 5) throw new Unsupported(210, T("Argumentos fuera de rango: 0x", "Arguments out of range: 0x") + Integer.toHexString(status));
        Memory.Ctx callee = new Memory.Ctx(f.ctx.mapId, f.ctx.eventId, ceId);
        // Only the arguments actually passed are stored (manual: "The values you provide ... are put into that Common
        // Event's Self Variable 0..."); the others keep their value. Yukino's clothes menu relies on it: it calls itself
        // through "Call Event: Variable" with no arguments and expects CSelf0 = 1, set before opening the window.
        int[] nv = new int[5];
        boolean[] setNumber = new boolean[5];
        for (int i = 0; i < numbers; i++) { nv[i] = m.get(a.getInt(start + 1 + i), f.ctx); setNumber[i] = true; }
        String[] sv = new String[strings];
        for (int i = 0; i < strings; i++) {
            if (((status >> (12 + i)) & 1) != 0) sv[i] = m.expand(s.optString(literalOffset + i, ""), f.ctx);
            else sv[i] = m.getS(a.getInt(start + 1 + numbers + i), f.ctx);
        }
        if (TRACE != null) TRACE.accept("CALL " + ceId + " " + ce.optString("name", "") + " " + java.util.Arrays.toString(java.util.Arrays.copyOf(nv, numbers)) + " " + java.util.Arrays.toString(sv) + " @ " + f.origin + ":" + (f.pc - 1));
        Frame frame = new Frame(ce.getJSONArray("commands"), callee, T("Común ", "Common ") + ceId + " " + ce.optString("name", ""));
        if (returns) {
            long slot = ce.optLong("returnId", -1);
            if (slot >= 0 && slot < 100) {
                frame.returnAddress = a.getInt(start + 1 + numbers + strings);
                frame.returnSlot = (int) slot;
                frame.returnCtx = f.ctx;
            }
        }
        for (int i = 0; i < 5; i++) if (setNumber[i]) m.set(1600000 + i, nv[i], callee);
        for (int i = 0; i < strings; i++) m.setS(1600005 + i, sv[i], callee);
        push(frame);
    }

    private void push(Frame frame) throws Unsupported {
        if (stack.size() > CALL_LEVELS + 1) throw new Unsupported(210, T("Profundidad de llamadas excedida", "Call depth exceeded"));
        stack.push(frame);
    }
}
