package org.wolfnative.sample;

import static org.junit.Assert.assertEquals;

import android.graphics.Bitmap;
import android.graphics.Paint;
import org.json.JSONObject;
import org.junit.Test;

/** Text layout rules, with a fixed-width font: every character is half the font size wide. */
public class WolfTextTest {
    private static final class FixedPaint extends Paint {
        private float size;
        @Override public void setTextSize(float s) { size = s; }
        @Override public float getTextSize() { return size; }
        @Override public float measureText(String text) { return text.length() * size / 2; }
    }

    private static final WolfText.Env ENV = new WolfText.Env() {
        public int color(int index) { return 0; }
        public Bitmap icon(int n) { return null; }
        public Bitmap image(String path) { return null; }
    };

    private static WolfText.Layout picture(String text) {
        return WolfText.layout(text, new FixedPaint(), ENV, 10, 0, 4, 0, new WolfCompatibility(new JSONObject()));
    }

    /** X of the first glyph drawn for the given character. */
    private static float x(WolfText.Layout layout, String glyph) {
        for (WolfText.Step s : layout.steps) if (s.kind == WolfText.GLYPH && glyph.equals(s.text)) return s.x;
        throw new AssertionError("no glyph " + glyph);
    }

    private static float baseline(WolfText.Layout layout, String glyph) {
        for (WolfText.Step s : layout.steps) if (s.kind == WolfText.GLYPH && glyph.equals(s.text)) return s.baseline;
        throw new AssertionError("no glyph " + glyph);
    }

    /** Universal window of the 2.x/3.x base systems: name and price share the row, the price ends at \ax[W]. */
    @Test public void baseSystemRowPutsThePriceAtTheRight() {
        WolfText.Layout l = picture("\\f[10]Cola\n\\ax[200]\n<R>\\ay[0]300Y");
        assertEquals(0, x(l, "C"), 0);
        assertEquals(180, x(l, "3"), 0);
        assertEquals(baseline(l, "C"), baseline(l, "3"), 0);
    }

    /** Manual, Special Characters: <R> right-aligns the text that FOLLOWS; only \mx and \ax end at a line break. */
    @Test public void alignmentCarriesOverLineBreaks() {
        WolfText.Layout l = picture("Cola\\ax[200]<R>\n\\ay[0]300Y");
        assertEquals(0, x(l, "C"), 0);
        assertEquals(180, x(l, "3"), 0);
    }

    /** WOLF 1.31 base system: a whole price column in one picture, "<R>\space[4]\cself[6]". */
    @Test public void columnIsAlignedOnEveryLine() {
        WolfText.Layout l = picture("<R>\\space[4]12345\n67\n890");
        assertEquals(0, x(l, "1"), 0);
        assertEquals(15, x(l, "6"), 0);
        assertEquals(10, x(l, "8"), 0);
    }

    /** Official sample game's staff roll: one <C> centres all the lines; <L> goes back to the default. */
    @Test public void centreLastsUntilAnotherAlignment() {
        WolfText.Layout l = picture("<C>ABCDEFGH\nIJ\n<L>KL");
        assertEquals(15, x(l, "I"), 0);
        assertEquals(0, x(l, "K"), 0);
    }

    /** Arguments are read like C atoi, as the variable codes already are (Memory.atoi). */
    @Test public void partlyNumericArguments() {
        assertEquals(120, x(picture("\\ax[120-0]A"), "A"), 0);
        assertEquals(-8, x(picture("\\mx[ -8px]A"), "A"), 0);
        assertEquals(0, x(picture("\\ax[]A"), "A"), 0);
    }
}
