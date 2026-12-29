package neurix.ui;

import neurix.hw.Native;

/** Software renderer. Everything is drawn into a back buffer, clipped to one rectangle, then copied to the screen. */
public final class Graphics {
    public static final int TOP = 1, BOTTOM = 2, ALL = 3;
    private static final int MAX_RADIUS = 16, BLUR = 26;
    public static Graphics screen;

    public final int width, height;
    private final int framebuffer, pitch; private final int[] px;
    private int cx, cy, cr, cb;                                          // clip: left, top, right, bottom
    private final byte[][] corner = new byte[MAX_RADIUS + 1][];          // antialiased corner masks by radius
    private final int[] soft = new int[2 * BLUR];                        // shadow edge profile

    public Graphics(int framebuffer, int pitch, int width, int height) {
        this.framebuffer = framebuffer; this.pitch = pitch; this.width = width; this.height = height;
        px = new int[width * height];
        for (int r = 1; r <= MAX_RADIUS; r++) {
            byte[] m = corner[r] = new byte[r * r];
            for (int y = 0; y < r; y++) for (int x = 0; x < r; x++) {
                int n = 0;                                               // 8x8 samples against the circle
                for (int s = 0; s < 64; s++) { int dx = 16 * (r - x) - 2 * (s & 7) - 1, dy = 16 * (r - y) - 2 * (s >> 3) - 1; if (dx * dx + dy * dy <= 256 * r * r) n++; }
                m[y * r + x] = (byte) Math.min(255, n * 4);
            }
        }
        for (int i = 0; i < soft.length; i++) { int t = i * 256 / (soft.length - 1); soft[i] = Math.min(255, (t * t >> 8) * (768 - 2 * t) >> 8); }
        clip(bounds());
    }
    /** Blends s over d. An alpha of 0 keeps d, 255 gives s. */
    public static int mix(int d, int s, int a) {
        a += a >> 7;
        int rb = ((s & 0xff00ff) * a + (d & 0xff00ff) * (256 - a) >>> 8) & 0xff00ff, g = ((s & 0xff00) * a + (d & 0xff00) * (256 - a) >>> 8) & 0xff00;
        return rb | g;
    }
    public Rect bounds() { return new Rect(0, 0, width, height); }
    public Rect clip() { return new Rect(cx, cy, cr - cx, cb - cy); }
    public void clip(Rect r) { r = r.and(bounds()); cx = r.x(); cy = r.y(); cr = cx + r.w(); cb = cy + r.h(); }

    public void flush(Rect r) {
        r = r.and(bounds());
        int from = Native.addressOf(px) + 12;
        for (int y = r.y(); y < r.y() + r.h(); y++) Native.copyWords(framebuffer + y * pitch + r.x() * 4, from + (y * width + r.x()) * 4, r.w());
    }
    public void fill(int x, int y, int w, int h, int c) { fill(x, y, w, h, c, 255); }
    public void fill(int x, int y, int w, int h, int c, int alpha) {
        int x0 = Math.max(x, cx), x1 = Math.min(x + w, cr), y1 = Math.min(y + h, cb); int[] p = px;
        if (x0 >= x1) return;
        for (int j = Math.max(y, cy); j < y1; j++) {
            int row = j * width;
            if (alpha >= 255) Native.fillWords(Native.addressOf(p) + 12 + (row + x0) * 4, c, x1 - x0);
            else for (int i = row + x0, e = row + x1; i < e; i++) p[i] = mix(p[i], c, alpha);
        }
    }
    public void round(int x, int y, int w, int h, int r, int c) { round(x, y, w, h, r, ALL, c, 255); }
    public void round(int x, int y, int w, int h, int r, int corners, int c, int alpha) {
        r = Math.min(Math.min(r, MAX_RADIUS), Math.min(w, h) / 2);
        if (r <= 0) { fill(x, y, w, h, c, alpha); return; }
        int top = (corners & TOP) != 0 ? r : 0, bottom = (corners & BOTTOM) != 0 ? r : 0; byte[] m = corner[r]; int[] p = px;
        fill(x, y + top, w, h - top - bottom, c, alpha);
        for (int e = 0; e < 2; e++) for (int j = 0; j < (e == 0 ? top : bottom); j++) {
            int py = e == 0 ? y + j : y + h - 1 - j, row = py * width;
            if (py < cy || py >= cb) continue;
            fill(x + r, py, w - 2 * r, 1, c, alpha);
            for (int i = 0; i < r; i++) {
                int a = (m[j * r + i] & 255) * alpha / 255, l = x + i, q = x + w - 1 - i;
                if (l >= cx && l < cr) p[row + l] = mix(p[row + l], c, a);
                if (q >= cx && q < cr) p[row + q] = mix(p[row + q], c, a);
            }
        }
    }
    /** A blurred rectangle is separable, so a shadow is one edge profile per axis. */
    private int edge(int at, int length) { int d = Math.min(at, length - 1 - at) + BLUR; return d < 0 ? 0 : d >= soft.length ? 255 : soft[d]; }
    public void shadow(Rect w) {
        int sx = w.x(), sy = w.y() + 8, right = w.x() + w.w(); int[] p = px;
        int x0 = Math.max(cx, sx - BLUR), x1 = Math.min(cr, right + BLUR), y1 = Math.min(cb, sy + w.h() + BLUR);
        for (int y = Math.max(cy, sy - BLUR); y < y1; y++) {
            int ay = edge(y - sy, w.h()) * 120 >> 8, row = y * width; boolean inside = y >= w.y() + 12 && y < w.y() + w.h() - 12;
            for (int x = x0; x < x1; x++) {
                if (inside && x >= sx && x < right) { x = right - 1; continue; }       // hidden by the window
                p[row + x] = mix(p[row + x], 0x05070c, ay * edge(x - sx, w.w()) >> 8);
            }
        }
    }
    public void image(int x, int y, int[] src, int w, int h) {
        int x0 = Math.max(x, cx), x1 = Math.min(x + w, cr), y1 = Math.min(y + h, cb);
        if (x0 < x1) for (int j = Math.max(y, cy); j < y1; j++) System.arraycopy(src, (j - y) * w + x0 - x, px, j * width + x0, x1 - x0);
    }
    public void icon(int x, int y, Icon ic) {
        int x0 = Math.max(x, cx), x1 = Math.min(x + ic.w, cr), y1 = Math.min(y + ic.h, cb); int[] p = px, s = ic.argb;
        for (int j = Math.max(y, cy); j < y1; j++) for (int i = x0, d = j * width, o = (j - y) * ic.w - x; i < x1; i++) {
            int c = s[o + i], a = c >>> 24;
            if (a != 0) p[d + i] = mix(p[d + i], c, a);
        }
    }
    public int letter(Font f, int x, int y, char ch, int c) {
        int k = Font.index(ch); int[] g = f.glyphs; int gw = g[k], gx = x + g[k + 2], gy = y + g[k + 3];
        int x0 = Math.max(gx, cx), x1 = Math.min(gx + gw, cr), y1 = Math.min(gy + g[k + 1], cb); byte[] s = f.pixels; int[] p = px;
        if (x0 < x1) for (int j = Math.max(gy, cy); j < y1; j++) for (int i = x0, d = j * width, o = g[k + 5] + (j - gy) * gw - gx; i < x1; i++) {
            int a = s[o + i] & 255;
            if (a != 0) p[d + i] = mix(p[d + i], c, a);
        }
        return g[k + 4];
    }
    /** Draws s with y as the top of the line, and returns where it ended. */
    public int text(Font f, int x, int y, String s, int c) { for (int i = 0; i < s.length(); i++) x += letter(f, x, y, s.charAt(i), c); return x; }
    public void textRight(Font f, int x, int y, String s, int c) { text(f, x - f.width(s), y, s, c); }
    /** Shortens s with dots if it is wider than max. */
    public void textFit(Font f, int x, int y, int max, String s, int c) {
        if (f.width(s) <= max) { text(f, x, y, s, c); return; }
        int end = x + max - f.width("...");
        for (int i = 0; i < s.length() && x + f.advance(s.charAt(i)) <= end; i++) x += letter(f, x, y, s.charAt(i), c);
        text(f, x, y, "...", c);
    }
}
