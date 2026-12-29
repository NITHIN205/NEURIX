package neurix.ui;

/** An antialiased bitmap font covering ASCII. */
public final class Font {
    public static Font UI, BOLD, SMALL, TITLE, MONO;

    final int height, ascent; final int[] glyphs; final byte[] pixels;      // glyphs: width, height, x, y, advance, offset
    Font(int height, int ascent, int[] glyphs, byte[] pixels) { this.height = height; this.ascent = ascent; this.glyphs = glyphs; this.pixels = pixels; }

    static int index(char c) { return ((c < 32 || c > 126 ? '?' : c) - 32) * 6; }
    public int height() { return height; }
    public int advance(char c) { return glyphs[index(c) + 4]; }
    public int width(String s) { int w = 0; for (int i = 0; i < s.length(); i++) w += advance(s.charAt(i)); return w; }
}
