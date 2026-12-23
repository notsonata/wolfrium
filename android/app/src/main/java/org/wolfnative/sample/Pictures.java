package org.wolfnative.sample;

import android.graphics.*;
import org.json.JSONArray;
import java.util.ArrayList;
import java.util.Map;
import java.util.TreeMap;

/**
 * Event command 150 (Picture) state and drawing, after the editor manual ("Event Command Picture").
 * args: 0 flags, 1 number, 2 process time, 3/4 divisions (file) or size (simple window), 5 pattern, 6 opacity,
 * 7/8 position, 9 zoom (width), 10 angle (0.1°), 11 string variable with the file (types 1 and 4), 14 last number of
 * a range, 15-17 colour RGB (%), 18 zoom height. Any value -1000000 means "Same" (keep the previous value).
 * flags: bits 0-3 action (0 show, 1 move, 2 erase, 3 delay reset); 4-6 type (0 file, 1 file by string variable,
 * 2 string, 3 simple window, 4 simple window by string variable); 8-11 display (0 normal, 1 add, 2 subtract,
 * 3 multiply, 15 same); 12-15 anchor (0 top-left, 1 centre, 2 bottom-left, 3 top-right, 4 bottom-right);
 * 0x10000 relative; 0x100000 separate width/height zoom; 0x1000000 range. Layout inferred from Sample 3.6 and WOLF 2 data.
 */
final class Pictures {
    private static String T(String es, String en) { return AppLanguage.tr(es, en); }
    static final int SAME = -1000000;
    static boolean DEBUG = false;
    static final int X = 0, Y = 1, ZW = 2, ZH = 3, OP = 4, ANG = 5;

    interface Env {
        Bitmap bitmap(String name);
        void approximate(int code, String reason);
        /** Text engine resources and settings: colours/icons, base font (system variable 8), Game.dat spacing. */
        WolfText.Env text();
        Paint textPaint();
        int baseFont();
        int textPadding();
        int lineSpacing();
        /** The text of a string picture: variables expanded (plugins may replace it). */
        default String string(String raw, Memory m, Memory.Ctx c) { return m.expand(raw, c); }
        /** System variable 11, sampled once by Show. */
        int textSpeed();
        /** Last touch position in game pixels, or null. */
        int[] mouse();
    }

    private static final class Pending {
        final long due;
        final Runnable apply;
        Pending(long due, Runnable apply) { this.due = due; this.apply = apply; }
    }

    static final class Pic implements Cloneable {
        int opacityOffset;

        /** Copy the live state. Bitmaps and immutable layout data may be shared, but not timers or arrays. */
        Pic duplicate() {
            try {
                Pic p = (Pic)super.clone();
                p.color = color.clone(); p.colorFrom = colorFrom.clone();
                p.from = from.clone(); p.to = to.clone();
                p.correct = correct.clone(); p.flash = flash.clone(); p.correctFrom = correctFrom.clone();
                p.blinkRgb = blinkRgb.clone();
                p.typing = typing == null ? null : typing.duplicate();
                p.pending = null; // a scheduled command addresses the original slot
                return p;
            } catch (CloneNotSupportedException ex) { throw new AssertionError(ex); }
        }
        int zOrder;
        float scaleFromX = 100, scaleFromY = 100, scaleToX = 100, scaleToY = 100;
        long scaleStart;
        int scaleTime;
        ArrayList<Pending> pending;

        void schedule(long due, Runnable action) {
            if (pending == null) pending = new ArrayList<>();
            int i = pending.size();
            while (i > 0 && pending.get(i-1).due > due) i--;
            pending.add(i, new Pending(due, action));
        }
        void advance(long frame) {
            if (pending == null) return;
            while (!pending.isEmpty() && pending.get(0).due <= frame) pending.remove(0).apply.run();
            if (pending.isEmpty()) pending = null;
        }
        float scale(boolean horizontal, long frame) {
            float from = horizontal ? scaleFromX : scaleFromY, to = horizontal ? scaleToX : scaleToY;
            long elapsed = frame - scaleStart;
            if (elapsed < 0) return from;
            if (elapsed >= scaleTime) return to;
            return from + (to - from) * elapsed / scaleTime;
        }
        void scaleTo(int x, int y, int time, long frame, boolean immediate) {
            scaleFromX = scale(true, frame);
            scaleFromY = scale(false, frame);
            scaleToX = x; scaleToY = y; scaleTime = time;
            scaleStart = frame + (time == 0 && !immediate ? 1 : 0);
        }
        int type, anchor, blend, divX = 1, divY = 1, pattern = 1, w, h;
        int[] color = {100, 100, 100};
        /** Colour at the start of the running Show/Move transition (interpolated to `color` like position/opacity). */
        int[] colorFrom = {100, 100, 100};
        String source = "";
        /**
         * The decoded image this picture shows, held for as long as the picture lives: a picture on screen never depends
         * on the shared cache (which may evict it while many full-screen layers are visible) and is never re-decoded.
         */
        Bitmap image;
        String imageSource;
        /** Multiply layer over white, for Android versions without BlendMode (see overWhite). */
        Bitmap overWhite, overWhiteOf;
        float[] from = new float[6], to = new float[6];
        long start, end;
        boolean dying, delayedErase;
        /** Effect command state: draw position shift, colour correction and a decaying flash (manual: Effect). */
        float shiftX, shiftY;
        /** Effect Color Correct (ramps from correctFrom to correct over correctTime) and Flash (WolfEffects). */
        int[] correct = {0, 0, 0}, flash = {0, 0, 0};
        float[] correctFrom = {0, 0, 0};
        int correctTime, flashTime;
        long correctStart, flashStart;
        /** Effect Blink A (5) / B (6): RGB amount, interval, start frame (WolfEffects.blinkA/blinkB). */
        int blinkKind, blinkInterval;
        int[] blinkRgb = {0, 0, 0};
        long blinkStart;
        float blinkShare(long frame) {
            long k = frame - blinkStart + 1;
            return blinkKind == 5 ? WolfEffects.blinkA(blinkInterval, k) : blinkKind == 6 ? WolfEffects.blinkB(blinkInterval, k) : 0;
        }
        float correctNow(int ch, long frame) { return WolfEffects.ramp(correctFrom[ch], correct[ch], correctTime, frame - correctStart + 1); }
        /** Effect Shake (WolfEffects.shake): amplitude, 1x duration, times, frame the command ran. */
        int shakeX, shakeY, shakeDuration, shakeTimes;
        long shakeStart;
        /** Picture effect Zoom: scale around a point in screen coordinates, independent of Picture zoom. */
        float effectZoomFrom = 1, effectZoomTo = 1;
        int effectZoomX, effectZoomY, effectZoomTime;
        long effectZoomStart;
        float effectZoom(long frame) {
            return WolfEffects.ramp(effectZoomFrom, effectZoomTo, effectZoomTime, frame - effectZoomStart + 1);
        }
        int pulseX, pulseY, pulseInterval, pulseRest;
        long pulseStart;
        float pulseScaleX(long frame) { return WolfEffects.pulse(pulseX, pulseInterval, pulseRest, frame - pulseStart + 1); }
        float pulseScaleY(long frame) { return WolfEffects.pulse(pulseY, pulseInterval, pulseRest, frame - pulseStart + 1); }
        WolfText.Layout layout;
        int layoutRevision;
        // Empty replacement can inherit the reported size without retaining any visible glyphs.
        float priorWidth, priorHeight;
        long textStart;
        long firstTextPass;
        boolean skippedSecondPass;
        Typing typing;
        /** Auto Switch Pattern (Effect 8/9/10): one, loop or round trip; interval 0 = none. */
        int animFrom, animTo, animInterval, animMode;
        long animStart;
        int patternAt(long frame) {
            if (animInterval <= 0) return pattern;
            return WolfEffects.pattern(animMode, pattern, animFrom, animTo, animInterval, frame - animStart);
        }
        int textSpeed, textFont;
        float value(int k, long frame) {
            if (frame < start) return from[k];
            float t = end <= start ? 1 : Math.min(1, Math.max(0, (frame - start) / (float) (end - start)));
            return from[k] + (to[k] - from[k]) * t;
        }
        boolean done(long frame) { return frame >= end; }
        /** Colour channel k at `frame` (100 = unchanged), over the same transition as value(). */
        float colorNow(int k, long frame) {
            if (frame < start) return colorFrom[k];
            float t = end <= start ? 1 : Math.min(1, Math.max(0, (frame - start) / (float) (end - start)));
            return colorFrom[k] + (color[k] - colorFrom[k]) * t;
        }
    }

    final TreeMap<Integer, Pic> map = new TreeMap<>();
    private final TreeMap<Integer, Pic> erasedInfo = new TreeMap<>();
    private long erasedInfoFrame = -1;
    WolfCompatibility compat;
    // Absolute frame of the first event pass, independent of process uptime or a map transfer.
    long openingFrame = Long.MIN_VALUE;
    private long firstTextFrame = Long.MIN_VALUE, firstRubyFrame = Long.MIN_VALUE;
    private long skippedPass = Long.MIN_VALUE;
    private final Env env;
    private final Paint paint = new Paint();
    private final Rect src = new Rect();
    private final RectF dst = new RectF();

    Pictures(Env env) { this.env = env; paint.setFilterBitmap(false); }

    void clear() {
        map.clear(); erasedInfo.clear(); erasedInfoFrame = -1;
        firstTextFrame = firstRubyFrame = Long.MIN_VALUE;
        skippedPass = Long.MIN_VALUE;
    }

    /** In WOLF 2.20/2.22 the clock advances during a skipped draw, but the
     * first control pass must wait. Called before events (including Show and
     * Info) on an intermediate tick of a multi-tick display callback. */
    void skipTextPass(long frame) {
        if (compat == null || !compat.picturePassTiming) return;
        skippedPass = frame;
        for (Pic p : map.values()) {
            if (p.type != 2) continue;
            if (p.firstTextPass == frame) {
                p.firstTextPass++;
                if (p.typing != null) p.typing.firstControl = p.firstTextPass;
            } else if (p.textStart + 1 == frame) {
                p.skippedSecondPass = true;
                if (p.typing != null) p.typing.initialControlPass = frame;
            }
        }
    }

    /**
     * Pictures on screen for a save file: WOLF saves keep them (SavePart5), so a load shows e.g. Yukino's day/time bar
     * (CE ■常時バー), which the game only draws again when its menu closes. Moves are saved at their target values;
     * running effects (shake, blink, flash) are not kept.
     */
    org.json.JSONArray snapshot() throws org.json.JSONException {
        org.json.JSONArray out = new org.json.JSONArray();
        for (Map.Entry<Integer, Pic> e : map.entrySet()) {
            Pic p = e.getValue();
            if (p.dying) continue;
            org.json.JSONArray to = new org.json.JSONArray();
            for (float v : p.to) to.put((double) v);
            out.put(new org.json.JSONObject().put("n", e.getKey()).put("type", p.type).put("anchor", p.anchor).put("blend", p.blend)
                .put("divX", p.divX).put("divY", p.divY).put("pattern", p.pattern).put("w", p.w).put("h", p.h)
                .put("color", new org.json.JSONArray(p.color)).put("source", p.source).put("to", to)
                .put("zOrder", p.zOrder).put("scaleX", p.scaleToX).put("scaleY", p.scaleToY).put("opacityOffset", p.opacityOffset)
                .put("priorWidth", p.priorWidth).put("priorHeight", p.priorHeight).put("textFont", p.textFont));
        }
        return out;
    }

    void restore(org.json.JSONArray saved, long frame) {
        openingFrame = Long.MIN_VALUE;
        if (saved == null) return;
        for (int i = 0; i < saved.length(); i++) {
            org.json.JSONObject o = saved.optJSONObject(i);
            if (o == null) continue;
            Pic p = new Pic();
            p.type = o.optInt("type"); p.anchor = o.optInt("anchor"); p.blend = o.optInt("blend");
            p.divX = o.optInt("divX", 1); p.divY = o.optInt("divY", 1); p.pattern = o.optInt("pattern", 1);
            p.w = o.optInt("w"); p.h = o.optInt("h"); p.source = o.optString("source", "");
            p.zOrder = o.optInt("zOrder");
            p.opacityOffset = o.optInt("opacityOffset");
            p.scaleFromX = p.scaleToX = (float)o.optDouble("scaleX", 100);
            p.scaleFromY = p.scaleToY = (float)o.optDouble("scaleY", 100);
            p.priorWidth = (float)o.optDouble("priorWidth", 0);
            p.priorHeight = (float)o.optDouble("priorHeight", 0);
            p.textFont = o.optInt("textFont", 0);
            org.json.JSONArray c = o.optJSONArray("color"), to = o.optJSONArray("to");
            for (int k = 0; c != null && k < 3; k++) p.color[k] = c.optInt(k, 100);
            System.arraycopy(p.color, 0, p.colorFrom, 0, 3);
            for (int k = 0; to != null && k < p.to.length; k++) p.to[k] = p.from[k] = (float) to.optDouble(k, 0);
            p.start = p.end = frame;
            p.textStart = frame; p.textSpeed = 1000000; // saved pictures restore fully visible
            if (p.type == 2) p.typing = Typing.completed();
            map.put(o.optInt("n"), p);
        }
    }

    private static int raw(JSONArray a, int i) { return i < a.length() ? a.optInt(i, SAME) : SAME; }
    // A queued move already has resolved numbers (m == null). SAME is relative to the preceding move.
    private static int val(JSONArray a, int i, int current, Memory m, Memory.Ctx c) { int r = raw(a, i); return r == SAME ? current : m == null ? r : m.get(r, c); }
    private static float val(JSONArray a, int i, float current, Memory m, Memory.Ctx c) { int r = raw(a, i); return r == SAME ? current : m == null ? r : m.get(r, c); }

    void command(JSONArray a, JSONArray s, Memory m, Memory.Ctx c, long frame) {
        int f = a.optInt(0), mode = f & 15, type = (f >> 4) & 7, blend = (f >> 8) & 15, anchor = (f >> 12) & 15;
        boolean relative = (f & 0x10000) != 0, split = (f & 0x100000) != 0, range = (f & 0x1000000) != 0, keepAnchor = (f & 0x400000) != 0;
        int first = m.get(a.optInt(1), c);
        if (mode == 3) {
            // Reset Delay CANCELS the actions still waiting out their delay (2.22 FUN_004a5700 removes them from the
            // pending list). Measured in Misao: a move delayed 60 frames never happens.
            int last = range ? val(a, 2, first, m, c) : first;
            for (Pic p : map.subMap(Math.min(first, last), true, Math.max(first, last), true).values()) {
                p.pending = null;
                if (p.start > frame) {
                    System.arraycopy(p.from, 0, p.to, 0, p.to.length);
                    System.arraycopy(p.colorFrom, 0, p.color, 0, p.colorFrom.length);
                    p.start = p.end = frame; p.dying = false;
                }
            }
            return;
        }
        int time = Math.max(0, val(a, 2, 0, m, c));
        if (mode == 2) {
            int last = range ? val(a, 5, first, m, c) : first;
            ArrayList<Integer> ids = new ArrayList<>(map.subMap(Math.min(first, last), true, Math.max(first, last), true).keySet());
            // args[3]: delay before erasing (editor: "Picture Erase: ... / 0(10) Frames" = time 0, delay 10). Yukino's
            // Pmessage erases its window with delay 10; a message that follows within those frames still finds it.
            int delay = a.length() > 3 ? Math.max(0, val(a, 3, 0, m, c)) : 0;
            if (Interpreter.TRACE != null) Interpreter.TRACE.accept("PICERASE " + first + "-" + last + " time " + time + " delay " + delay + " " + ids);
            for (int n : ids) {
                Pic p = map.get(n);
                if (time == 0 && delay == 0) {
                    if (compat.legacyPictures) {
                        if (erasedInfoFrame != frame) erasedInfo.clear();
                        erasedInfoFrame = frame;
                        erasedInfo.put(n, p);
                    }
                    map.remove(n);
                    continue;
                }
                if (delay > 0 && compat.pictureEffects37) {
                    p.schedule(frame + delay, () -> {
                        retarget(p, frame + delay, time);
                        p.to[OP] = 0; p.dying = true; p.delayedErase = true;
                    });
                    continue;
                }
                retarget(p, frame, time);
                p.start += delay; p.end += delay;
                p.to[OP] = 0; p.dying = true; p.delayedErase = delay > 0;
            }
            return;
        }
        if (mode != 0 && mode != 1) { env.approximate(150, T("Acción de imagen ", "Picture action ") + mode); return; }
        int last = range ? val(a, 14, first, m, c) : first;
        if (Interpreter.TRACE != null && mode == 1) Interpreter.TRACE.accept("PICMOVE " + first + (last != first ? "-" + last : "") + " time " + time + " args " + a);
        if (mode == 1 && compat.pictureEffects37 && a.length() > 13) {
            int delay = Math.max(0, val(a, 13, 0, m, c));
            if (delay > 0) {
                JSONArray move = new JSONArray();
                for (int i = 0; i < a.length(); i++) {
                    int v = raw(a, i);
                    if ((i >= 3 && i <= 10 || i >= 15 && i <= 18) && v != SAME) v = m.get(v, c);
                    move.put(i == 13 ? 0 : v);
                }
                long due = frame + delay;
                for (Map.Entry<Integer,Pic> e : map.subMap(Math.min(first,last), true, Math.max(first,last), true).entrySet()) {
                    int id = e.getKey();
                    e.getValue().schedule(due, () -> apply(id, 1, type, blend, anchor, relative, split, keepAnchor,
                            time, move, s, null, null, due));
                }
                return;
            }
        }
        for (int n = Math.min(first, last); n <= Math.max(first, last); n++) apply(n, mode, type, blend, anchor, relative, split, keepAnchor, time, a, s, m, c, frame);
    }

    /** Starts a new interpolation from the current values; "Same" fields keep the previous target, not the mid-transition value. */
    private void retarget(Pic p, long frame, int time) {
        for (int k = 0; k < 6; k++) p.from[k] = p.value(k, frame);
        for (int k = 0; k < 3; k++) p.colorFrom[k] = Math.round(p.colorNow(k, frame));
        p.start = frame; p.end = frame + time;
    }

    private void apply(int n, int mode, int type, int blend, int anchor, boolean relative, boolean split, boolean keepAnchor, int time,
                       JSONArray a, JSONArray s, Memory m, Memory.Ctx c, long frame) {
        Pic p = map.get(n);
        boolean fresh = p == null;
        if (mode == 1 && fresh) return; // move does nothing on an empty slot
        if (fresh) { p = new Pic(); p.to[ZW] = p.to[ZH] = 100; p.to[OP] = 255; System.arraycopy(p.to, 0, p.from, 0, 6); map.put(n, p); }
        retarget(p, frame, time);
        // args[13]: delay before the transition starts (editor: "time(delay) Frames").
        int delay = a.length() > 13 ? Math.max(0, val(a, 13, 0, m, c)) : 0;
        p.start += delay; p.end += delay;
        p.dying = false;
        if (mode == 0) {
            String text = type == 2 ? env.string(s.optString(0, ""), m, c) : null;
            if (type == 2 && text.isEmpty() && p.type == 2 && compat.legacyPictures) {
                float[] previous = size(p, null);
                p.priorWidth = previous[0]; p.priorHeight = previous[1];
            } else {
                p.priorWidth = p.priorHeight = 0;
            }
            p.type = type;
            p.typing = null;
            if (type == 1 || type == 4) p.source = m.getS(raw(a, 11), c);
            else p.source = type == 2 ? text : m.expand(s.optString(0, ""), c);
            if (type == 2) {
                p.pattern = 1; p.animInterval = 0;
                p.layout = null; p.textStart = frame; p.textSpeed = env.textSpeed();
                p.firstTextPass = frame == skippedPass ? frame + 1 : frame;
                p.skippedSecondPass = false;
                if (compat.controlsOnFirstUse && !text.isEmpty()) {
                    if (firstTextFrame == Long.MIN_VALUE) firstTextFrame = frame;
                    if (firstRubyFrame == Long.MIN_VALUE && text.contains("\\r[")) firstRubyFrame = frame;
                }
                // Sys8 is sampled by Show, even when the game changes it again before the first query or draw.
                p.textFont = env.baseFont();
            }
            if (Interpreter.TRACE != null) Interpreter.TRACE.accept("PIC " + n + " type " + type + " blend " + blend + " " + p.source.replace((char) 10, '|'));
            if (p.source.startsWith("<") && !(type == 3 || type == 4) && type != 2) env.approximate(150, T("Imagen especial ", "Special picture ") + p.source);
        }
        // The anchor is a Show option only (manual: Display Type); moves keep it.
        if (anchor <= 4 && mode == 0) p.anchor = anchor;
        if (blend != 15) p.blend = blend;
        if (p.type <= 1) {
            if (mode == 0) { p.divX = Math.max(1, val(a, 3, p.divX, m, c)); p.divY = Math.max(1, val(a, 4, p.divY, m, c)); }
            int pattern = val(a, 5, p.pattern, m, c);
            if (raw(a, 5) != SAME || mode == 0) { p.pattern = pattern; if (mode == 0) p.animInterval = 0; }
        } else if (p.type >= 3) {
            int w = val(a, 3, p.w, m, c), h = val(a, 4, p.h, m, c);
            if (mode == 0 || w > 0) p.w = w;
            if (mode == 0 || h > 0) p.h = h;
        }
        p.to[OP] = val(a, 6, p.to[OP], m, c);
        float x = val(a, 7, relative ? 0 : p.to[X], m, c), y = val(a, 8, relative ? 0 : p.to[Y], m, c);
        p.to[X] = relative ? p.to[X] + x : x;
        p.to[Y] = relative ? p.to[Y] + y : y;
        p.to[ZW] = val(a, 9, p.to[ZW], m, c);
        p.to[ZH] = split ? val(a, 18, p.to[ZH], m, c) : p.to[ZW];
        p.to[ANG] = val(a, 10, p.to[ANG], m, c);
        // Colour presence is encoded in args[12]; (0,0,0) is an explicit black tint, while
        // the 0x1000000 "Same" form may also carry three zero placeholders.
        if (a.length() > 17 && (a.optInt(12) & 0x2000000) != 0) {
            int r = val(a, 15, p.color[0], m, c), g = val(a, 16, p.color[1], m, c), b = val(a, 17, p.color[2], m, c);
            p.color = new int[]{r, g, b};
        } else if (a.length() <= 12 || (a.optInt(12) & 0x1000000) == 0) {
            // No colour section: WOLF stores a field only when it differs from the editor default, so the colour is the
            // default 100,100,100 ("Same" is stored explicitly with 0x1000000). Yukino CE87 shows its logos with
            // (0,0,0), which Game.exe draws black (measured), then fades them in with such a Move.
            p.color = new int[]{100, 100, 100};
        }
        // A new picture fades in over `time`; with a delay it stays hidden until the delay ends.
        if (fresh && mode == 0 && (time > 0 || delay > 0)) { System.arraycopy(p.to, 0, p.from, 0, 6); p.from[OP] = 0; }
        if (mode == 0 && fresh) System.arraycopy(p.color, 0, p.colorFrom, 0, 3); // a new picture starts at its colour
        if (DEBUG) android.util.Log.d("WolfNative", "PIC " + n + " mode " + mode + " type " + p.type + " '" + p.source.replace('\n', '|') + "' at " + p.to[X] + "," + p.to[Y] + " size " + p.w + "x" + p.h + " zoom " + p.to[ZW] + " anchor " + p.anchor + " op " + p.to[OP] + " args " + a);
    }

    /**
     * 290 Effect on pictures: args [flags, time, first, last, p1, p2, p3]; effect = bits 4-7:
     * 0 flash (RGB add decaying over time), 1 colour correct (RGB add), 2 draw position shift (X, Y).
     * Other picture effects are handled below or recorded as approximations.
     */
    void effect(JSONArray a, Memory m, Memory.Ctx c, long frame) {
        int f = a.optInt(0), effect = (f >> 4) & 15, time = Math.max(0, m.get(a.optInt(1), c));
        int first = m.get(a.optInt(2), c), last = m.get(a.optInt(3), c);
        int p1 = m.get(a.optInt(4), c), p2 = m.get(a.optInt(5), c), p3 = m.get(a.optInt(6), c);
        // Effects in editor order: 0 Flash, 1 Adjust Color, 2 Shift Position, 3 Shake, 4 Zoom, 5 Blink A, 6 Blink B,
        // 8 Auto Switch Pattern (One), 9 (Loop), 10 (Round Trip): manual p.93.
        // 15 copies one source TO each specified ID. 16 moves the source to another ID.
        if ((f == 0xf0 || f == 0x100 && first == last) && a.optInt(7) == 0) {
            Pic source = map.get(p1);
            if (source == null) return;
            if (f == 0x100) {
                if (p1 != first) { map.remove(p1); map.put(first, source); }
            } else {
                for (long id = Math.min(first,last); id <= Math.max(first,last); id++)
                    if (id != p1) map.put((int)id, source.duplicate());
            }
            return;
        }
        if (f == 0xe0 && time == 0 && a.optInt(7) == 0) {
            for (Pic p : map.subMap(Math.min(first,last), true, Math.max(first,last), true).values())
                p.opacityOffset = p1;
            return;
        }
        // 0x1c0 is Z order (28), distinct from 0xc0 (12). Both support queued effects.
        if (f == 0xc0 || f == 0x1c0 || f == 0x20 && a.length() >= 8) {
            int delay = Math.max(0, m.get(a.optInt(7), c));
            long start = frame + delay;
            for (Pic p : map.subMap(Math.min(first,last), true, Math.max(first,last), true).values()) {
                if (f == 0xc0) {
                    if (delay == 0) p.scaleTo(p1, p2, time, frame, compat.immediateScaleQuery);
                    else p.schedule(start, () -> p.scaleTo(p1, p2, time, start, false));
                } else if (f == 0x1c0) {
                    if (delay == 0) p.zOrder = p1;
                    else p.schedule(start + 1, () -> p.zOrder = p1);
                } else if (delay == 0) { p.shiftX = p1; p.shiftY = p2; }
                else p.schedule(start + 1, () -> { p.shiftX = p1; p.shiftY = p2; });
            }
            return;
        }
        boolean supported = effect <= 10;
        if ((f & ~0xF0) != 0 || !supported) { env.approximate(290, T("Efecto de imagen ", "Picture effect ") + effect + " (0x" + Integer.toHexString(f) + ")"); return; }
        for (Pic p : map.subMap(Math.min(first, last), true, Math.max(first, last), true).values()) {
            if (effect >= 8) { p.animFrom = p1; p.animTo = p2; p.animInterval = Math.max(1, time); p.animStart = frame; p.animMode = effect; }
            else if (effect == 5 || effect == 6) {
                // Interval 0 or all RGB 0 stops it (manual).
                p.blinkKind = time <= 0 || p1 == 0 && p2 == 0 && p3 == 0 ? 0 : effect;
                p.blinkRgb = new int[]{p1, p2, p3}; p.blinkInterval = time; p.blinkStart = frame;
            }
            else if (effect == 3) { p.shakeX = p1; p.shakeY = p2; p.shakeTimes = p3; p.shakeDuration = time; p.shakeStart = frame; }
            else if (effect == 4) {
                p.effectZoomFrom = p.effectZoom(frame - 1);
                p.effectZoomTo = p3 / 100f;
                p.effectZoomX = p1; p.effectZoomY = p2;
                p.effectZoomTime = time; p.effectZoomStart = frame;
            }
            else if (effect == 7) {
                p.pulseX = p1; p.pulseY = p2; p.pulseInterval = time;
                p.pulseRest = p3; p.pulseStart = frame;
            }
            else if (effect == 2) { p.shiftX = p1; p.shiftY = p2; }
            else if (effect == 1) {
                for (int ch = 0; ch < 3; ch++) p.correctFrom[ch] = p.correctNow(ch, frame - 1);
                p.correct = new int[]{p1, p2, p3}; p.correctTime = time; p.correctStart = frame;
            }
            else { p.flash = new int[]{p1, p2, p3}; p.flashStart = frame; p.flashTime = time; }
        }
    }

    /** Opaque copy of a multiply layer composited over white (pre-Android 10 multiply), kept with the picture. */
    private Bitmap overWhite(Pic p, Bitmap b) {
        if (p.overWhite == null || p.overWhiteOf != b) {
            Bitmap w = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(w);
            c.drawColor(Color.WHITE);
            c.drawBitmap(b, 0, 0, null);
            p.overWhite = w; p.overWhiteOf = b;
        }
        return p.overWhite;
    }

    /** The picture's image, decoded once per source and then kept by the picture itself. */
    private Bitmap image(Pic p) {
        if (p.image == null || !p.source.equals(p.imageSource)) {
            Bitmap b = env.bitmap(p.source);
            if (b == null) return null; // retried on the next frame
            p.image = b; p.imageSource = p.source;
        }
        return p.image;
    }

    /** Unzoomed size of a picture's content (file cell, string block or window). */
    float[] size(Pic p, WolfUi ui) {
        if (p.type == 2) {
            if (p.source.isEmpty()) return new float[]{p.priorWidth, p.priorHeight};
            WolfText.Layout l = layout(p);
            return new float[]{l.width, l.height};
        }
        if (p.type >= 3) return new float[]{p.w, p.h};
        Bitmap b = image(p);
        return b == null ? new float[]{0, 0} : new float[]{b.getWidth() / (float) p.divX, b.getHeight() / (float) p.divY};
    }

    private int textRevision;
    /** The player's text settings changed: every string picture is laid out again when next needed. */
    void invalidateText() { textRevision++; }

    /** String picture layout (same text engine as Show Message), cached until the text or the text settings change. */
    WolfText.Layout layout(Pic p) {
        if (p.layout == null || p.layoutRevision != textRevision) {
            p.layout = WolfText.layout(p.source, env.textPaint(), env.text(),
                    p.textFont > 0 ? p.textFont : env.baseFont(), env.textPadding(), env.lineSpacing(), 0, compat);
            p.layoutRevision = textRevision;
        }
        return p.layout;
    }

    /** Game.exe 004c2d50 advances once per logic tick, including the Show tick.
     * 00488290 queries the truncated counter BEFORE the tick's draw. A fractional
     * speed accumulates rounding across ticks, so multiplying by elapsed differs.
     * Keep the cursor on the picture so skipped draws and repeated queries agree. */
    static final class Typing implements Cloneable {
        Typing duplicate() {
            try { return (Typing)super.clone(); }
            catch (CloneNotSupportedException ex) { throw new AssertionError(ex); }
        }
        long next, firstControl;
        int deferredTicks;
        double counter, rate;
        int step, used, length, visible, wait;
        boolean instant, paused, done, restored, leadingRuby;
        int rubyOverhead;
        double rubyCounter;
        long stoppedRubyStart = Long.MIN_VALUE;
        long initialControlPass = Long.MIN_VALUE;
        boolean pendingControl;

        static Typing completed() {
            Typing t = new Typing();
            t.done = t.restored = true;
            return t;
        }

        static int units(WolfText.Step s, WolfCompatibility rules, boolean query) {
            if (s.kind == WolfText.WAIT || s.kind == WolfText.PAUSE || s.kind == WolfText.INSTANT_ON ||
                    s.kind == WolfText.INSTANT_OFF || s.kind == WolfText.SPEED) return 0;
            if (s.kind != WolfText.GLYPH || s.text == null) return 1;
            // The FE0E added by WolfUi.plainGlyphs is for Paint only. An actual
            // selector in the source still has its own step and keeps its cost.
            if (s.sourceCodePoint >= 0) return rules.pictureCharUnits(s.sourceCodePoint);
            int n = textUnits(s.text, rules);
            if (s.ruby == null) return n;
            // Status and visible base have different costs. A short ruby can
            // report completion immediately in 3.271 (even before any ink).
            if (query && rules.shortRubyQuery) return n - 2;
            if (query && rules.modernRuby) return n;
            if (rules.modernRuby) return n + 1;
            return 2 * n;
        }

        static int textUnits(String text, WolfCompatibility rules) {
            int n = 0;
            for (int i = 0; i < text.length();) {
                int c = text.codePointAt(i);
                n += rules.pictureCharUnits(c);
                i += Character.charCount(c);
            }
            return n;
        }

        void advance(WolfText.Layout layout, long frame, WolfCompatibility rules) {
            if (restored || frame < next) return;
            while (next <= frame) {
                // at up to one unit per tick, a leading annotation
                // takes one extra unit once the first full unit has accumulated.
                int required = length + (leadingRuby && counter >= 1 ? 1 : 0);
                // A standalone annotation has its own completion clock on older players.
                // Keep it separate from the base glyph's display budget (124 vs 150).
                double query = rubyOverhead != 0 ? rubyCounter : counter;
                boolean complete = required <= (int)query + 1 - rate;
                // A cold control pass can delay the next status read by one tick.
                // Sample the cursor before advancing it. Plain glyphs, previously
                // completed annotations and controls already consumed are unaffected.
                // A jump over the pending read must not freeze it into a pause.
                done = complete && !(pendingControl && next == frame);
                pendingControl = false;
                if (next == initialControlPass && !done && counter >= 1 && step < layout.steps.size()) {
                    WolfText.Step current = layout.steps.get(step);
                    pendingControl = current.ruby != null && (rules.modernRuby || rules.shortRubyQuery)
                            || current.kind == WolfText.WAIT || current.kind == WolfText.PAUSE
                            || (step > 0 && layout.steps.get(step - 1).styleAfter);
                }
                // 3.271 can report 1 on creation, 0 during fractional progress,
                // then 1 again. Do not latch the first positive query.
                if (rules.shortRubyQuery && leadingRuby && counter > 0 && counter < 1) done = false;
                if (stoppedRubyStart != Long.MIN_VALUE && frame > stoppedRubyStart) done = false;
                if ((done && step == layout.steps.size()) || rate == 0 || paused ||
                        (counter == 50000000 && wait == 0 && step == layout.steps.size())) {
                    next = frame + 1;
                    return;
                }
                next++;
                // A leading ruby run starts its counter with the first control pass.
                // Other strings accumulate even before their first control is parsed.
                boolean deferred = next <= firstControl;
                if (deferred && !layout.steps.isEmpty() && layout.steps.get(0).ruby != null &&
                        !rules.modernRuby && !rules.shortRubyQuery) {
                    // The encoded run still accrues time before its first draw.
                    if (rubyOverhead != 0) rubyCounter += rate;
                    continue;
                }
                if (wait > 0) {
                    if (--wait > 0) continue;
                } else {
                    counter = Math.min(50000000, counter + rate);
                    if (rules.earlyTyping) counter = (float)counter;
                    if (rubyOverhead != 0) {
                        // 2.x spends the annotation and three control units on the
                        // first pass, retaining at least one unit. At instant speed
                        // the surplus matters (boundary-extremes and boundary-long).
                        rubyCounter = Math.max(1, rubyCounter + rate);
                        if (rules.earlyTyping) rubyCounter = (float)rubyCounter;
                    }
                }
                while (step < layout.steps.size()) {
                    WolfText.Step s = layout.steps.get(step);
                    if (deferred && s.kind != WolfText.GLYPH) {
                        if (s.kind == WolfText.SPEED) deferredTicks++;
                        break;
                    }
                    int cost = units(s, rules, false);
                    // The marker must be reached before the pause can stop the clock.
                    // It does not consume the following character's display budget.
                    boolean marker = s.kind == WolfText.WAIT || s.kind == WolfText.PAUSE;
                    if (!instant && (int)counter < used + (marker ? 1 : cost)) break;
                    step++;
                    used += cost;
                    if (instant) counter = Math.max(counter, used);
                    if (s.kind == WolfText.GLYPH) visible++;
                    else if (s.kind == WolfText.SPEED) {
                        rate = (s.value <= 0 ? 1000000 : s.value) / 30.0;
                        counter = used + (rules.resetPictureSpeed ? 0 : 1 + deferredTicks);
                        deferredTicks = 0;
                    } else {
                        if (s.kind == WolfText.INSTANT_ON) instant = true;
                        if (s.kind == WolfText.INSTANT_OFF) instant = false;
                        if (s.kind == WolfText.WAIT) { wait = 16; break; }
                        if (s.kind == WolfText.PAUSE) { paused = true; break; }
                    }
                }
            }
        }
    }

    private Typing typing(Pic p, long frame) {
        WolfText.Layout l = layout(p);
        if (p.typing == null) {
            Typing t = p.typing = new Typing();
            t.next = p.textStart;
            // The 2.20/2.22 presentation probes distinguish a real skipped
            // pass from an ordinary second tick. Other players retain their
            // separately measured opening behavior.
            t.firstControl = compat.picturePassTiming ? p.firstTextPass :
                (p.textStart == openingFrame + 1 ||
                (p.textStart == openingFrame && compat.earlyTyping)) ? openingFrame + 2 : p.textStart;
            t.rate = Math.max(0, p.textSpeed) / 30.0;
            boolean ruby = !l.steps.isEmpty() && l.steps.get(0).ruby != null;
            // 3.271 only at startup. 3.691 first use may be much later in the event.
            // Track Show time, not the first draw, since an event can poll before drawing.
            if (p.skippedSecondPass || (compat.controlsAtStartup && p.textStart == openingFrame) ||
                    (compat.controlsOnFirstUse && (p.textStart == firstTextFrame ||
                            (ruby && p.textStart == firstRubyFrame)))) t.initialControlPass = p.textStart + 1;
            t.leadingRuby = (compat.modernRuby || compat.shortRubyQuery) && t.rate <= 1 && ruby;
            if (ruby && l.steps.size() == 1) {
                if (!compat.modernRuby && !compat.shortRubyQuery && t.rate > 1)
                    t.rubyOverhead = 3 + Typing.textUnits(l.steps.get(0).ruby, compat);
                t.rubyCounter = -t.rubyOverhead;
                if (t.leadingRuby && t.rate == 0) t.stoppedRubyStart = p.textStart;
            }
            if (t.firstControl > t.next && !l.steps.isEmpty() && l.steps.get(0).kind == WolfText.SPEED &&
                    !compat.resetPictureSpeed && t.rate > 0) t.rate = 1;
            for (WolfText.Step s : l.steps) t.length += Typing.units(s, compat, true);
        }
        p.typing.advance(l, frame, compat);
        return p.typing;
    }

    int revealed(Pic p, long frame) {
        Typing t = typing(p, frame);
        return t.restored ? p.layout.glyphs : t.visible;
    }

    void confirmText(long frame) {
        for (Pic p : map.values()) {
            if (p.type != 2 || frame <= p.textStart || !p.source.contains("\\!")) continue;
            typing(p, frame - 1).paused = false;
        }
    }

    private static int band(int id) {
        return id < -99999 ? 0 : id < 0 ? 1 : id < 100000 ? 2 : 3;
    }

    /** 124/28 uses Z within a picture band. 29 ignores Z. Higher ID wins a tie. */
    int topAt(int x, int y, long frame, WolfUi ui, boolean useZ) {
        int best = -2000000000, z = 0;
        boolean found = false;
        for (Map.Entry<Integer, Pic> e : map.descendingMap().entrySet()) {
            if (found && band(e.getKey()) != band(best)) break;
            Pic p = e.getValue();
            if (!p.dying && (!found || p.zOrder > z) && covers(p, x, y, frame, ui)) {
                best = e.getKey(); z = p.zOrder; found = true;
                if (!useZ) break;
            }
        }
        return best;
    }

    boolean hover(Pic p, long frame, WolfUi ui) {
        int[] mouse = env.mouse();
        if (mouse == null) return false;
        return covers(p, mouse[0], mouse[1], frame, ui);
    }

    private boolean covers(Pic p, int px, int py, long frame, WolfUi ui) {
        float[] sz = size(p, ui);
        float w = sz[0] * p.value(ZW, frame) * p.scale(true, frame) / 10000f;
        float h = sz[1] * p.value(ZH, frame) * p.scale(false, frame) / 10000f;
        float ax = p.anchor == 1 ? .5f : p.anchor == 3 || p.anchor == 4 ? 1 : 0, ay = p.anchor == 1 ? .5f : p.anchor == 2 || p.anchor == 4 ? 1 : 0;
        float left = p.value(X, frame) + p.shiftX - ax * w, top = p.value(Y, frame) + p.shiftY - ay * h;
        return px >= Math.min(left, left+w) && px < Math.max(left, left+w)
            && py >= Math.min(top, top+h) && py < Math.max(top, top+h);
    }

    // The player normally truncates the remaining delta, not the absolute result.
    // Keep the fade's displayed alpha separate from the value returned to events.
    private int queryValue(Pic p, int field, long frame) {
        if (frame < p.start) return (int)p.from[field];
        if (frame >= p.end) return (int)p.to[field];
        double remaining = (double)(p.end - frame) / (p.end - p.start);
        double delta = (p.to[field] - p.from[field]) * remaining;
        if ((field == X || field == Y) && compat.truncatePosition ||
                (field == ZW || field == ZH) && compat.truncateZoom) return (int)(p.to[field] - delta);
        return (int)p.to[field] - (int)delta;
    }

    /**
     * Set Variable+ "Picture Number" items (wolfrpg-map-parser set_variable_plus.hexpat PictureField): 0/1 X/Y,
     * 2/3 width/height, 4 pattern, 5 opacity, 6 angle, 8 mouse hover, 9 in use, 10 string done, 11/12 zoom W/H,
     * 13-20 free-transform corners (TL, TR, BL, BR X/Y; -1 without picture, 0 when not in free mode).
     */
    int info(int n, int item, long frame, WolfUi ui) { return info(n, item, frame, ui, false); }

    /**
     * corrected (124 flag 0x40, WOLF 3.704+): X/Y and zoom after the effects. Measured on GamePro 3.717 (picture at
     * 100,50, effect shift +7,+5 and effect zoom 200% around 0,0): X 207, Y 105, zoom 200, width/height unchanged —
     * the zoom moves the position around its centre first, then the shift (and shake) is added.
     */
    int info(int n, int item, long frame, WolfUi ui, boolean corrected) {
        Pic p = map.get(n);
        if (item == 7 && p != null && compat.pictureEffects37) {
            int horizontal = info(n, 11, frame, ui, corrected);
            return horizontal == 100 ? info(n, 12, frame, ui, corrected) : horizontal;
        }
        if (corrected && p != null && (item == 0 || item == 1 || item == 11 || item == 12)) {
            float zoom = p.effectZoom(frame);
            int[] shake = WolfEffects.shake(p.shakeX, p.shakeY, p.shakeDuration, p.shakeTimes, frame - p.shakeStart + 1);
            if (item == 0) return Math.round(p.effectZoomX + (queryValue(p, X, frame) - p.effectZoomX) * zoom + p.shiftX + shake[0]);
            if (item == 1) return Math.round(p.effectZoomY + (queryValue(p, Y, frame) - p.effectZoomY) * zoom + p.shiftY + shake[1]);
            float value = queryValue(p, item == 11 ? ZW : ZH, frame) * zoom * (item == 11 ? p.pulseScaleX(frame) : p.pulseScaleY(frame));
            return compat.pictureEffects37 ? (int)(value * p.scale(item == 11, frame) / 100f) : Math.round(value);
        }
        // Still in use through the entire fade. update() removes it at the end.
        if (item == 9) return p == null || p.dying && p.done(frame) ? 0 : 1;
        if (p == null && compat.legacyPictures && erasedInfoFrame == frame) p = erasedInfo.get(n);
        if (p == null) return -1;
        if ((item == 2 || item == 3) && compat.pictureEffects37 && p.type >= 3 && p.source.startsWith("<"))
            return (int)(size(p, ui)[item-2] * queryValue(p, item == 2 ? ZW : ZH, frame) / 100f);
        switch (item) {
            case 0: return queryValue(p, X, frame);
            case 1: return queryValue(p, Y, frame);
            case 2: return p.type == 2 ? (int)size(p, ui)[0] : Math.round(size(p, ui)[0]);
            case 3: return Math.round(size(p, ui)[1]);
            case 4: return p.patternAt(frame);
            case 5:
                if (!p.dying) return queryValue(p, OP, frame) + (corrected ? p.opacityOffset : 0);
                int alpha = (int)p.from[OP];
                if (!compat.legacyFadeQuery || frame < p.start || p.delayedErase && frame == p.start) return alpha;
                return alpha - queryValue(p, OP, frame);
            case 6: return queryValue(p, ANG, frame);
            case 8: return hover(p, frame, ui) ? 1 : 0;
            case 10: return p.type == 2 ? (typing(p, frame).done ? 1 : 0) : -1;
            case 11: return queryValue(p, ZW, frame);
            case 12: return queryValue(p, ZH, frame);
            default:
                if (item >= 13 && item <= 20) return p.type == 2 ? -1 : 0;
                env.approximate(124, T("Información de imagen ", "Picture information ") + item); return 0;
        }
    }

    /** Removes pictures whose erase fade finished. */
    void update(long frame) {
        if (erasedInfoFrame != frame) erasedInfo.clear();
        for (Pic p : map.values()) if (p.pending != null) p.advance(frame);
        map.values().removeIf(p -> p.dying && p.done(frame));
    }

    private final ArrayList<Pic> drawOrder = new ArrayList<>();
    /** Draws one picture band. Stable sort retains ID order within each Z. */
    void draw(Canvas canvas, int lo, int hi, long frame, WolfUi ui) {
        boolean sorted = true;
        int last = Integer.MIN_VALUE;
        for (Pic p : map.subMap(lo, true, hi, true).values()) {
            if (p.zOrder < last) sorted = false;
            last = p.zOrder;
            drawOrder.add(p);
        }
        if (!sorted) drawOrder.sort((a,b) -> Integer.compare(a.zOrder, b.zOrder));
        try { for (Pic p : drawOrder) draw(canvas, p, frame, ui); }
        finally { drawOrder.clear(); }
    }

    private void draw(Canvas canvas, Pic p, long frame, WolfUi ui) {
        int[] shake = WolfEffects.shake(p.shakeX, p.shakeY, p.shakeDuration, p.shakeTimes, frame - p.shakeStart + 1);
        float x = p.value(X, frame) + p.shiftX + shake[0], y = p.value(Y, frame) + p.shiftY + shake[1], zw = p.value(ZW, frame) / 100f, zh = p.value(ZH, frame) / 100f;
        float effectZoom = p.effectZoom(frame);
        x = p.effectZoomX + (x - p.effectZoomX) * effectZoom;
        y = p.effectZoomY + (y - p.effectZoomY) * effectZoom;
        zw *= effectZoom * p.pulseScaleX(frame) * p.scale(true, frame+1) / 100f;
        zh *= effectZoom * p.pulseScaleY(frame) * p.scale(false, frame+1) / 100f;
        int alpha = Math.max(0, Math.min(255, Math.round(p.value(OP, frame)) + p.opacityOffset));
        if (alpha == 0 && p.blend != 3) return;
        float w, h;
        Bitmap b = null;
        if (p.type == 2) {
            WolfText.Layout l = layout(p);
            w = l.width; h = l.height;
        } else if (p.type >= 3) {
            w = p.w; h = p.h;
            if (!p.source.startsWith("<")) b = image(p);
        } else {
            b = image(p);
            if (b == null) return;
            w = b.getWidth() / (float) p.divX; h = b.getHeight() / (float) p.divY;
        }
        float ax = p.anchor == 1 ? .5f : p.anchor == 3 || p.anchor == 4 ? 1 : 0, ay = p.anchor == 1 ? .5f : p.anchor == 2 || p.anchor == 4 ? 1 : 0;
        paint.reset(); paint.setFilterBitmap(false); paint.setAlpha(alpha);
        if (p.blend == 1) paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
        // Blend 2 Subtract (manual: screen RGB minus image RGB). Android has no subtract mode; from Android 10 it is
        // exact as invert, add, invert: 1 - min(1, (1 - D) + S) = max(0, D - S) (see subtract below). Older versions
        // keep DARKEN, the closest available mode.
        else if (p.blend == 2) {
            if (android.os.Build.VERSION.SDK_INT >= 29) paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
            else paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DARKEN));
        }
        else if (p.blend == 3) {
            // Multiply (manual: screen RGB x image RGB, 255 = 1, opacity ignored). PorterDuff MULTIPLY also multiplies
            // alpha, so the transparent parts of the layer erased what was beneath to black (Treasure Hunter Claire's
            // portrait, Yukino's "...j.png" CG layers). BlendMode.MULTIPLY is the separable blend: transparent = no change.
            paint.setAlpha(255);
            if (android.os.Build.VERSION.SDK_INT >= 29) paint.setBlendMode(BlendMode.MULTIPLY);
            else paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.MULTIPLY));
        }
        float[] rgb = new float[3];
        for (int k = 0; k < 3; k++)
            rgb[k] = 100 * WolfEffects.colorScale(p.colorNow(k, frame) + p.correctNow(k, frame) + WolfEffects.flash(p.flash[k], p.flashTime, frame - p.flashStart + 1)
                + p.blinkRgb[k] * p.blinkShare(frame));
        if (rgb[0] != 100 || rgb[1] != 100 || rgb[2] != 100) {
            ColorMatrix cm = new ColorMatrix();
            cm.setScale(rgb[0] / 100f, rgb[1] / 100f, rgb[2] / 100f, 1);
            paint.setColorFilter(new ColorMatrixColorFilter(cm));
        }
        canvas.save();
        canvas.translate(x, y);
        if (p.value(ANG, frame) != 0 && p.type <= 1) canvas.rotate(p.value(ANG, frame) / 10f);
        canvas.scale(zw, zh);
        canvas.translate(-ax * w, -ay * h);
        boolean subtract = p.blend == 2 && android.os.Build.VERSION.SDK_INT >= 29;
        if (subtract) invert(canvas, w, h);
        if (p.type == 2) WolfText.draw(canvas, layout(p), revealed(p, frame), 0, 0, env.textPaint(), env.text(), alpha);
        else if (p.type >= 3) {
            // With the picture's paint: additive cursors and their 290 blink (My Cool Maid's save list) need it.
            if (b != null) ui.nineSlice(canvas, b, 0, 0, w, h, paint);
            else shape(canvas, p.source, w, h, alpha);
        } else {
            int cw = b.getWidth() / p.divX, ch = b.getHeight() / p.divY, index = Math.max(0, Math.min(p.divX * p.divY - 1, p.patternAt(frame) - 1));
            src.set((index % p.divX) * cw, (index / p.divX) * ch, (index % p.divX) * cw + cw, (index / p.divX) * ch + ch);
            dst.set(0, 0, w, h);
            // Before Android 10 the layer is first composited over white: multiplying by white changes nothing.
            canvas.drawBitmap(p.blend == 3 && android.os.Build.VERSION.SDK_INT < 29 ? overWhite(p, b) : b, src, dst, paint);
        }
        if (subtract) invert(canvas, w, h);
        canvas.restore();
    }

    private final Paint inverter = new Paint();

    /** Inverts the screen under the picture's area (white with DIFFERENCE: 1 - D); twice is the identity. */
    private void invert(Canvas canvas, float w, float h) {
        if (android.os.Build.VERSION.SDK_INT < 29) return;
        inverter.setColor(Color.WHITE);
        inverter.setBlendMode(BlendMode.DIFFERENCE);
        canvas.drawRect(0, 0, w, h, inverter);
    }

    /** Simple-window shapes from the manual: <SQUARE>, <LINE>, <CIRCLE>, <TRI-…>, <GRADX/Y-rgb-rgb>, with FRAME. */
    private void shape(Canvas c, String spec, float w, float h, int alpha) {
        Paint p = new Paint(paint);
        p.setColor(Color.argb(alpha, 255, 255, 255));
        boolean frame = spec.contains("FRAME");
        p.setStyle(frame ? Paint.Style.STROKE : Paint.Style.FILL);
        if (spec.startsWith("<SQUARE>")) c.drawRect(0, 0, w, h, p);
        else if (spec.startsWith("<LINE>")) { p.setStyle(Paint.Style.STROKE); c.drawLine(0, 0, w, h, p); }
        else if (spec.startsWith("<CIRCLE>")) c.drawOval(0, 0, w, h, p);
        else if (spec.startsWith("<TRI-")) {
            Path t = new Path();
            if (spec.startsWith("<TRI-UP")) { t.moveTo(w / 2, 0); t.lineTo(w, h); t.lineTo(0, h); }
            else if (spec.startsWith("<TRI-DOWN")) { t.moveTo(0, 0); t.lineTo(w, 0); t.lineTo(w / 2, h); }
            else if (spec.startsWith("<TRI-LEFT")) { t.moveTo(0, h / 2); t.lineTo(w, 0); t.lineTo(w, h); }
            else { t.moveTo(0, 0); t.lineTo(w, h / 2); t.lineTo(0, h); }
            t.close(); c.drawPath(t, p);
        } else if (spec.startsWith("<GRADX-") || spec.startsWith("<GRADY-")) {
            String[] parts = spec.substring(7).replace(">", "").split("-");
            if (parts.length >= 2) {
                int c0 = rgb(parts[0], alpha), c1 = rgb(parts[1], alpha);
                p.setShader(spec.startsWith("<GRADX") ? new LinearGradient(0, 0, w, 0, c0, c1, Shader.TileMode.CLAMP) : new LinearGradient(0, 0, 0, h, c0, c1, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, p);
            }
        } else env.approximate(150, T("Forma especial ", "Special shape ") + spec);
    }

    static int shapeLevel(char digit) { int d = Math.max(0, digit - '0'); return Math.min(255, d * 29); }

    private static int rgb(String digits, int alpha) {
        if (digits.length() < 3) return Color.argb(alpha, 255, 255, 255);
        // Each digit is digit * 29, capped at 255 (2.22 FUN_00488310: "d * 0x1d < 0x100 ? d * 0x1d : 0xff"), so 5 -> 145, 9 -> 255.
        int r = shapeLevel(digits.charAt(0)), g = shapeLevel(digits.charAt(1)), b = shapeLevel(digits.charAt(2));
        return Color.argb(alpha, r, g, b);
    }
}
