package org.wolfnative.sample;

import android.graphics.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Text layout shared by Show Message and string pictures, following the manual's "Special Characters Reference".
 * Variable insertion codes (\v, \s, \cself...) are expanded before layout; this handles the rest:
 * properties \f \m \c \E \N \- \font \A±, display control \\ \! \. \^ \> \< \mx \my \ax \ay \sp \space \r \i \img,
 * and alignment <L> <C> <R>. The layout is a list of steps in typing order: glyphs and timing controls.
 */
final class WolfText {
    // A face header may end in horizontal whitespace. Consume it only before the
    // header's line break, preserving indentation and intentional blank lines.
    static final java.util.regex.Pattern FACE = java.util.regex.Pattern.compile("^@(\\d+)(?:[ \\t]*\\r?\\n|\\r)?");

    static final int GLYPH = 0, PAUSE = 1, WAIT = 2, CLOSE = 3, INSTANT_ON = 4, INSTANT_OFF = 5, SPEED = 6, BREAK = 7;

    static final class Step {
        final int kind;
        /** Glyph: text (one character or a ruby base), image, position (top-left of the line box + baseline), style. */
        String text, ruby;
        int sourceCodePoint = -1; // Single glyph before Android's text presentation selector.
        Bitmap image;
        float x, baseline, size, width;
        int color;
        boolean edge;
        // Style changes have no ink or advance, but a picture query can observe
        // the boundary immediately after the preceding glyph.
        boolean styleAfter;
        /** \\cE[n] outline colour (-1 = black), \\wE[n] outline size in pixels (0 = default), \\cS[n] shadow colour, \\cR[n] ruby colour. */
        int edgeColor = -1, edgeSize, shadowColor = -1, rubyColor = -1;
        /** Typeface of a ont[n] change (null = the paint's base font). */
        Typeface face;
        /** WAIT frames or SPEED characters per second. */
        int value;
        Step(int kind) { this.kind = kind; }
    }

    static final class Layout {
        final List<Step> steps = new ArrayList<>();
        float width, height;
        boolean msGothicMessage;
        int glyphs;
    }

    /** Engine resources: colours (SysDB 12), icons (BasicData/iconNNN.png) and images relative to Data. */
    interface Env {
        int color(int index);
        Bitmap icon(int n);
        Bitmap image(String path);
        /** Game.dat sub font n (1-3) as shipped with the game, or null (keep the current font). */
        default Typeface font(int n) { return null; }
        // The player's text settings (GameSettings); these defaults change nothing.
        /** Factor on every text size. */
        default float textScale() { return 1; }
        /** Extra game pixels after each character and between lines. */
        default int letterSpacing() { return 0; }
        default int lineAdjust() { return 0; }
        /** 1: shadow on all text without an edge, -1: none, 0: as the caller asks. */
        default int textShadow() { return 0; }
    }

    private static float scaled(float size, float scale) { return scale == 1 ? size : Math.round(size * scale); }

    /**
     * Extra advance of edged (\E) glyphs: the 1 px outline on each side takes room on the PC player. Yukino's posting
     * site titles are "\E[18]" + "\-[2]..." (all 117 of them) and measure 276 px on the PC for a 266 px Arial run,
     * i.e. the -2 only cancels the outline; without this the titles overlapped. From one capture, not a probe.
     */
    static final int EDGE_ADVANCE = 2;

    /**
     * Bracket codes, longest first. The two-letter ones are in Game.exe 3.69's code table (.rdata 0xc2e1xx: \\cE \\wE
     * \\isize \\cS \\bx \\fR \\cR \\iS \\imgS \\se); 2.22 already reports a missing "]" for \\cE[ and \\cS[. Without them
     * Vampire Diary's 1,236 "\\cE[14]\\wE[2]" lines printed "E[14]E[2]" as text.
     */
    static final java.util.regex.Pattern BRACKET = java.util.regex.Pattern.compile(
        "\\\\(space|(?i:font)|imgS|img|isize|iS|sp|se|mx|my|ax|ay|cE|cS|cR|wE|fR|bx|[a-zA-Z]|-)\\[([^\\]]*)\\]");

    /**
     * Lays out text. baseSize: base font (system variable 8); padding: extra pixels between characters
     * (Game.dat text padding); lineSpacing: pixels between lines (Game.dat); alignWidth: reference width for
     * <C>/<R> (0 = the widest line).
     */
    static Layout layout(String text, Paint paint, Env env, int baseSize, int padding, float lineSpacing, float alignWidth) {
        return layout(text, paint, env, baseSize, padding, lineSpacing, alignWidth, null);
    }

    static Layout layout(String text, Paint paint, Env env, int baseSize, int padding, float lineSpacing,
                         float alignWidth, WolfCompatibility pictures) {
        Layout out = new Layout();
        // At 320x240 WOLF measures text pictures at double resolution. Retain half
        // pixels until the game asks for the integer width via Set Variable+.
        float unit = pictures != null && pictures.smallScreen ? 0.5f : 1f;
        Typeface base = paint.getTypeface(), face = null;
        float size = Math.max(1, baseSize), top = 0, yShift = 0, lineHeight = -1;
        float textScale = env.textScale();
        int letter = env.letterSpacing(), lineAdjust = env.lineAdjust();
        int color = 0, spacing = 0, edgeColor = -1, edgeSize = 0, shadowColor = -1, rubyColor = -1;
        boolean edge = false;
        List<List<Step>> lines = new ArrayList<>();
        List<Float> lineWidths = new ArrayList<>();
        List<Integer> lineAligns = new ArrayList<>();
        List<Float> refs = new ArrayList<>();
        float refX = -1;
        // <L>/<C>/<R> align all the text that FOLLOWS (manual, Special Characters); a line break ends only \mx and \ax.
        // The official sample's staff roll is one string with a single <C>, and the 1.31 base system right-aligns a whole
        // price column with a leading <R>. Reset per line, the prices of a row went back to x 0, over the names.
        int align = 0;
        // A line break at the very end adds no line (measured in Yukino's Game.exe, font 29:
        // "text\n" is 29 px high like "text", while "A\nB" is 64 and "A\n\nB" 99). Yukino's infomessage window sizes
        // itself from '\cself[5]\n\cself[6]' with an empty second line, so it used to be one line too tall.
        List<String> textLines = new ArrayList<>(java.util.Arrays.asList(text.replace("\r", "").split("\n", -1)));
        if (textLines.size() > 1 && textLines.get(textLines.size() - 1).isEmpty()) textLines.remove(textLines.size() - 1);
        for (String line : textLines) {
            if (pictures != null && !lines.isEmpty()) out.steps.add(new Step(BREAK));
            List<Step> glyphs = new ArrayList<>();
            int positioned = 0;
            boolean trailingAbsolute = false;
            // Line box = largest font actually drawn on the line; a leading \f[n] smaller than the base font shrinks it
            // (string pictures anchor the glyph tops at their y, which the base systems use to place their cursor bar).
            float x = 0, right = 0, maxSize = 0, forcedMax = 0;
            int i = 0;
            while (i < line.length()) {
                right = Math.max(right, x);
                char ch = line.charAt(i);
                if (ch == '<' && i + 2 < line.length() && line.charAt(i + 2) == '>' && "LCR".indexOf(line.charAt(i + 1)) >= 0) {
                    align = "LCR".indexOf(line.charAt(i + 1));
                    i += 3; continue;
                }
                if (ch == '\\' && i + 1 < line.length()) {
                    java.util.regex.Matcher m = BRACKET.matcher(line).region(i, line.length());
                    if (m.lookingAt()) {
                        String code = m.group(1), arg = m.group(2);
                        if (code.equalsIgnoreCase("font")) code = "font";
                        int n = parse(arg);
                        if (pictures != null && !out.steps.isEmpty() && (code.equals("mx") ||
                                code.equals("my") || code.equals("c") || code.equals("f"))) {
                            out.steps.get(out.steps.size() - 1).styleAfter = true;
                        }
                        if (pictures != null && (code.equals("my") || code.equals("ay"))) {
                            // Preserve the pen position of glyphs emitted before this control.
                            while (positioned < glyphs.size()) glyphs.get(positioned++).baseline = top;
                            if (code.equals("ay")) {
                                top = pictures.verticalOffset(n);
                                trailingAbsolute = m.end() == line.length();
                            } else top += pictures.verticalOffset(n);
                            i = m.end();
                            continue;
                        }
                        switch (code) {
                            case "f": if (n > 0) size = n; break;
                            case "m": forcedMax = n; break;
                            case "c": color = Math.max(0, n); break;
                            // Game.exe 3.69 FUN_00960e50: token 0x25 (\\cE) is the outline colour, token 0x24 (\\wE) picks the
                            // edged font handle (+0xec) drawn under the glyph when the edge is on; \\wE alone does not turn it on.
                            // Ranges as Retrom (GamePro.exe): colour -1..9999 (-1 = default black), size 1..5.
                            case "cE": edgeColor = Math.max(-1, Math.min(9999, n)); break;
                            case "wE": edgeSize = Math.max(1, Math.min(5, n)); break;
                            case "cS": shadowColor = Math.max(-1, Math.min(9999, n)); break;
                            case "cR": rubyColor = Math.max(-1, Math.min(9999, n)); break;
                            case "fR": case "bx": case "isize": case "se": break; // recognised, no layout effect here
                            case "-": spacing = n; break;
                            case "mx": x += n * unit; break;
                            case "my": yShift += n; break;
                            case "ax": x = n * unit; refX = x; break;
                            case "ay": top = n; break;
                            case "sp": { Step s = new Step(SPEED); s.value = n; out.steps.add(s); glyphs.add(s); break; }
                            case "space": lineHeight = n; break;
                            case "i": case "img": case "iS": case "imgS": {
                                Bitmap b = code.startsWith("img") ? env.image(arg) : env.icon(n);
                                Step s = new Step(GLYPH); s.image = b; s.x = x; s.size = size;
                                s.width = b == null ? 0 : b.getWidth();
                                x += s.width - padding - spacing;
                                if (b != null) maxSize = Math.max(maxSize, b.getHeight());
                                glyphs.add(s); out.steps.add(s);
                                break;
                            }
                            case "r": {
                                int comma = arg.indexOf(',');
                                Step s = new Step(GLYPH);
                                s.text = comma >= 0 ? arg.substring(0, comma) : arg;
                                s.ruby = comma >= 0 ? arg.substring(comma + 1) : null;
                                float drawn = scaled(size, textScale);
                                maxSize = Math.max(maxSize, drawn);
                                s.x = x; s.size = drawn; s.color = color; s.edge = edge; s.face = face;
                                style(s, edgeColor, edgeSize, shadowColor, rubyColor);
                                s.width = measure(paint, s.text, drawn, unit);
                                x += s.width - padding - spacing + letter + (edge ? advance(edgeSize, unit) : 0);
                                glyphs.add(s); out.steps.add(s);
                                break;
                            }
                            // \font[n] (manual): 0 = base font, 1-3 = Game.dat sub fonts; a font the game does not ship keeps the current one.
                            case "font": { Typeface t = n == 0 ? null : env.font(n); if (n == 0 || t != null) face = t; paint.setTypeface(face != null ? face : base); break; }
                            default: break; // unknown bracket codes: no layout effect
                        }
                        i = m.end();
                        continue;
                    }
                    char c2 = line.charAt(i + 1);
                    if (c2 == 'A' && i + 2 < line.length() && (line.charAt(i + 2) == '+' || line.charAt(i + 2) == '-')) { i += 3; continue; }
                    i += 2;
                    switch (c2) {
                        case '\\': ch = '\\'; break; // literal backslash: falls through to glyph below
                        case 'E': edge = true; continue;
                        case 'N': edge = false; continue;
                        case '!': { Step s = new Step(PAUSE); out.steps.add(s); glyphs.add(s); continue; }
                        case '.': { Step s = new Step(WAIT); s.value = 15; out.steps.add(s); glyphs.add(s); continue; }
                        case '^': { Step s = new Step(CLOSE); out.steps.add(s); glyphs.add(s); continue; }
                        case '>': { Step s = new Step(INSTANT_ON); out.steps.add(s); glyphs.add(s); continue; }
                        case '<': { Step s = new Step(INSTANT_OFF); out.steps.add(s); glyphs.add(s); continue; }
                        default: continue;
                    }
                    addGlyph(out, glyphs, String.valueOf(ch), paint, scaled(size, textScale), color, edge, face, unit);
                    Step g = glyphs.get(glyphs.size() - 1); style(g, edgeColor, edgeSize, shadowColor, rubyColor);
                    g.x = x; x += g.width - padding - spacing + letter + (edge ? advance(edgeSize, unit) : 0);
                    maxSize = Math.max(maxSize, g.size);
                    continue;
                }
                int cp = line.codePointAt(i), len = Character.charCount(cp);
                addGlyph(out, glyphs, line.substring(i, i + len), paint, scaled(size, textScale), color, edge, face, unit);
                Step g = glyphs.get(glyphs.size() - 1); style(g, edgeColor, edgeSize, shadowColor, rubyColor);
                g.x = x; x += g.width - padding - spacing + letter + (edge ? advance(edgeSize, unit) : 0);
                maxSize = Math.max(maxSize, g.size);
                i += len;
            }
            float boxSize = forcedMax > 0 ? scaled(forcedMax, textScale) : maxSize > 0 ? maxSize : scaled(size, textScale);
            right = Math.max(right, x);
            if (pictures != null && pictures.includeLastGlyph && !glyphs.isEmpty())
                right += padding + Math.max(0, spacing);
            lines.add(glyphs); lineWidths.add(right); lineAligns.add(align); refs.add(refX);
            float gap = lineHeight >= 0 ? lineHeight : lineSpacing;
            if (pictures == null) {
                gap += lineAdjust;
                for (Step s : glyphs) s.baseline = top + yShift + boxSize;
                out.height = Math.max(out.height, top + yShift + boxSize);
            } else {
                float end = top;
                boolean visible = false;
                for (int j = 0; j < glyphs.size(); j++) {
                    Step step = glyphs.get(j);
                    float y = j < positioned ? step.baseline : top;
                    step.baseline = (int)y + boxSize;
                    if (step.kind == GLYPH) {
                        visible = true;
                        end = y;
                        if (!pictures.lastTextHeight) out.height = Math.max(out.height, step.baseline);
                    }
                }
                if (visible && pictures.lastTextHeight) {
                    float height = (int)(pictures.trailingPosition ? top : end) + boxSize;
                    out.height = Math.max(0, height);
                }
                gap = pictures.pictureGap((int)gap) + lineAdjust;
                if ((trailingAbsolute && pictures.dropTrailingGap) || (!visible && !line.isEmpty())) gap = 0;
            }
            // \space[n] replaces the gap between lines ("linebreak height", manual p.135), not the whole advance:
            // Yukino's diary uses \f[22] with \space[16] and its ruled lines are exactly 38 px apart.
            top += boxSize + gap;
            refX = -1;
        }
        float widest = 0;
        for (float w : lineWidths) widest = Math.max(widest, w);
        float ref = alignWidth > 0 ? alignWidth : widest;
        for (int l = 0; l < lines.size(); l++) {
            int lineAlign = lineAligns.get(l);
            if (lineAlign == 0) continue;
            float r = refs.get(l) >= 0 ? refs.get(l) : ref, shift = lineAlign == 2 ? r - lineWidths.get(l) : (r - lineWidths.get(l)) / 2;
            for (Step s : lines.get(l)) s.x += shift;
        }
        out.width = Math.max(widest, alignWidth);
        for (Step s : out.steps) if (s.kind == GLYPH) out.glyphs++;
        paint.setTypeface(base);
        return out;
    }

    private static void style(Step s, int edgeColor, int edgeSize, int shadowColor, int rubyColor) {
        s.edgeColor = edgeColor; s.edgeSize = edgeSize; s.shadowColor = shadowColor; s.rubyColor = rubyColor;
    }

    /** Advance added by an edged glyph: the outline on both sides (1 px each by default, measured on Yukino). */
    private static float advance(int edgeSize, float unit) {
        return (edgeSize > 0 ? 2 * edgeSize : EDGE_ADVANCE) * unit;
    }

    private static float measure(Paint paint, String text, float size, float unit) {
        paint.setTextSize(size / unit);
        float width = Math.round(paint.measureText(text)) * unit;
        if (unit != 1) paint.setTextSize(size);
        return width;
    }

    private static void addGlyph(Layout out, List<Step> glyphs, String text, Paint paint, float size, int color, boolean edge, Typeface face, float unit) {
        Step s = new Step(GLYPH);
        s.sourceCodePoint = text.codePointAt(0);
        text = WolfUi.plainGlyphs(text);
        s.text = text; s.size = size; s.color = color; s.edge = edge; s.face = face;
        s.width = measure(paint, text, size, unit);
        glyphs.add(s); out.steps.add(s);
    }

    /** Code argument, read as C atoi like the variable codes: "\ax[120-0]" is 120. */
    private static int parse(String s) { try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return Memory.atoi(s); } }

    // Exclusive bottom of capital H from the line origin, sizes 8..48 in the PC
    // MS Gothic message raster. Keep images, subfonts and text pictures independent.
    private static final byte[] GOTHIC_BASELINES = {
         6, 7, 8, 9,10,11,12,13,14,14,15,16,17,18,19,20,
        20,21,22,23,24,25,26,26,27,28,29,30,31,31,32,33,
        34,35,36,37,37,38,39,40,41
    };

    static float baselineInset(float size, boolean gothic) {
        int index = (int) size - 8;
        if (gothic && index >= 0 && index < GOTHIC_BASELINES.length && size == (int) size)
            return size - GOTHIC_BASELINES[index];
        return size * 0.12f;
    }

    /** Draws the first `count` glyphs at (ox, oy). Edges (\E) are a dark 1 px outline; the default has none (manual). */
    static void draw(Canvas c, Layout layout, int count, float ox, float oy, Paint paint, Env env, int alpha) {
        draw(c, layout, count, ox, oy, paint, env, alpha, false);
    }

    static void draw(Canvas c, Layout layout, int count, float ox, float oy, Paint paint, Env env, int alpha, boolean shadow) {
        Typeface base = paint.getTypeface();
        try { drawSteps(c, layout, count, ox, oy, paint, env, alpha, base, shadow); } finally { paint.setTypeface(base); }
    }

    private static void drawSteps(Canvas c, Layout layout, int count, float ox, float oy, Paint paint, Env env, int alpha, Typeface base, boolean shadow) {
        if (env.textShadow() != 0) shadow = env.textShadow() > 0;
        int drawn = 0;
        for (Step s : layout.steps) {
            if (s.kind != GLYPH) continue;
            if (drawn++ >= count) break;
            if (s.image != null) {
                Paint p = new Paint(); p.setAlpha(alpha);
                c.drawBitmap(s.image, ox + s.x, oy + s.baseline - s.image.getHeight(), p);
                continue;
            }
            if (s.text == null) continue;
            paint.setTypeface(s.face != null ? s.face : base);
            paint.setTextSize(s.size);
            if (s.ruby != null) {
                paint.setTextSize(s.size / 2);
                float rw = paint.measureText(s.ruby);
                fill(c, s.ruby, ox + s.x + (s.width - rw) / 2, oy + s.baseline - s.size, paint, env.color(s.rubyColor >= 0 ? s.rubyColor : 13), alpha, s, env);
                paint.setTextSize(s.size);
            }
            float y = oy + s.baseline - baselineInset(s.size, layout.msGothicMessage && s.face == null);
            if (shadow && !s.edge) fill(c, s.text, ox + s.x + 1, y + 1, paint, s.shadowColor >= 0 ? env.color(s.shadowColor) : Color.BLACK, alpha * 200 / 255, null, env);
            fill(c, s.text, ox + s.x, y, paint, env.color(s.color), alpha, s, env);
        }
    }

    private static void fill(Canvas c, String text, float x, float y, Paint paint, int rgb, int alpha, Step style, Env env) {
        if (style != null && style.edge) {
            // \\wE[n]: n px of outline on each side (a stroke of 2n); default as before.
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(style.edgeSize > 0 ? 2 * style.edgeSize : Math.max(2, paint.getTextSize() / 8));
            int e = style.edgeColor >= 0 ? env.color(style.edgeColor) : Color.BLACK;
            paint.setColor(Color.argb(alpha, Color.red(e), Color.green(e), Color.blue(e)));
            c.drawText(text, x, y, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        paint.setColor(Color.argb(alpha, Color.red(rgb), Color.green(rgb), Color.blue(rgb)));
        c.drawText(text, x, y, paint);
    }
}
