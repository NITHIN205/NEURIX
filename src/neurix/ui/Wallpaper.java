package neurix.ui;

/** Procedural wallpapers: a sky gradient, a glow, stars and hazy ridges. Whole numbers only, at any size. */
public final class Wallpaper {
    public static final String[] NAMES = { "Dusk", "Glacier", "Midnight" };
    private static final int[][] SKY = { { 0x1b2547, 0x4b3f6b, 0xc06a63, 0xf4b780 }, { 0x3f7f9c, 0x74adbd, 0xb6d6d6, 0xf0eee0 }, { 0x060a18, 0x0c1630, 0x16305a, 0x2b5a7c } };
    private static final int[] HAZE = { 0xc97f6e, 0xa9cbd0, 0x24506f }, NEAR = { 0x141a2e, 0x15394a, 0x050812 }, GLOW = { 0xffdfae, 0xffffff, 0xbfe6f2 };
    private static final int[] SUN_X = { 690, 330, 720 }, SUN_Y = { 455, 250, 190 }, SUN_R = { 34, 26, 22 }, STARS = { 1500, 0, 700 };

    private static int hash(int x) { x ^= x >>> 16; x *= 0x7feb352d; x ^= x >>> 15; x *= 0x846ca68b; return x ^ x >>> 16; }
    /** Five octaves of linear value noise, about 0 to 1000. */
    private static int ridge(int x, int seed) {
        int v = 0;
        for (int o = 0; o < 5; o++) {
            int cell = 4096 >> o, i = x / cell, f = x % cell * 256 / cell, k = seed * 977 + o * 131;
            v += (hash(i + k) & 1023) * (256 - f) + (hash(i + 1 + k) & 1023) * f >> 9 + o;
        }
        return v;
    }
    public static void render(int[] px, int w, int h, int k) {
        // Shapes are placed in a 1024x768 space and scaled to the target.
        int glow = GLOW[k], gr = glow >> 16 & 255, gg = glow >> 8 & 255, gb = glow & 255, disc = SUN_R[k] * SUN_R[k], horizon = h * 55 / 100, soften = k == 2 ? 3 : 1;
        for (int y = 0; y < h; y++) {
            int t = Math.min(y * 768 / h * 1024 / 560, 1023) * 3, s = t >> 10, f = (t & 1023) >> 2, dy = y * 768 / h - SUN_Y[k], a = SKY[k][s], b = SKY[k][Math.min(s + 1, 3)];
            int sr = (a >> 16 & 255) * (256 - f) + (b >> 16 & 255) * f, sg = (a >> 8 & 255) * (256 - f) + (b >> 8 & 255) * f, sb = (a & 255) * (256 - f) + (b & 255) * f;
            for (int x = 0; x < w; x++) {
                int n = hash(y * 4099 + x), dx = x * 1024 / w - SUN_X[k], d2 = dx * dx + dy * dy;
                int g = Math.min(614400 / (d2 / 8 + 2400), 200);
                int r1 = sr + (gr * 256 - sr) / 256 * g / soften + (n & 255) >> 8, g1 = sg + (gg * 256 - sg) / 256 * g / soften + (n >> 8 & 255) >> 8, b1 = sb + (gb * 256 - sb) / 256 * g / soften + (n >> 16 & 255) >> 8;
                int c = Math.min(r1, 255) << 16 | Math.min(g1, 255) << 8 | Math.min(b1, 255);       // noise hides banding
                if (STARS[k] != 0 && y < horizon && (hash(n) >>> 1) % STARS[k] == 0) c = Graphics.mix(c, 0xffffff, (60 + (n >>> 24) * 3 / 4) * (horizon - y) / horizon);
                if (disc > d2) c = Graphics.mix(c, glow, Math.min(255, (disc - d2) * 5));
                px[y * w + x] = c;
            }
        }
        for (int l = 0; l < 5; l++) {
            int color = Graphics.mix(HAZE[k], NEAR[k], 30 + l * 56), base = 470 + l * 62, amp = 210 - l * 22, fade = h / 4, haze = 70 - l * 12;
            int[] shade = new int[fade + 1];
            for (int i = 0; i <= fade; i++) shade[i] = Graphics.mix(color, HAZE[k], haze * i / fade);
            for (int x = 0; x < w; x++) {
                int top = (base * 256 - (ridge(x * 16384 / w * (3 + l) / 4 + 9000 * l, l + k * 7) - 330) * amp / 4) * h / 768, first = top >> 8;       // 24.8 fixed point
                for (int y = Math.max(first, 0); y < h; y++) {
                    int c = shade[Math.min(y - first, fade)], i = y * w + x;
                    px[i] = y == first ? Graphics.mix(px[i], c, 255 - (top & 255)) : c;
                }
            }
        }
    }
}
