/* Procedural wallpapers: a sky gradient, a glow, stars and hazy mountain ridges.
 * Integer maths only, and it renders at any size, so previews reuse it. */
#include "gfx.h"

const char *wallpaper_names[WALLPAPERS] = { "Dusk", "Glacier", "Midnight" };
static const struct { u32 sky[4], haze, near, glow; int stars, gx, gy; } P[WALLPAPERS] = {
    { { 0x1b2547, 0x4b3f6b, 0xc06a63, 0xf4b780 }, 0xc97f6e, 0x141a2e, 0xffdfae, 1, 690, 455 },
    { { 0x3f7f9c, 0x74adbd, 0xb6d6d6, 0xf0eee0 }, 0xa9cbd0, 0x15394a, 0xffffff, 0, 330, 250 },
    { { 0x060a18, 0x0c1630, 0x16305a, 0x2b5a7c }, 0x24506f, 0x050812, 0xbfe6f2, 2, 720, 190 },
};
static u32 hash(u32 x) { x ^= x >> 16; x *= 0x7feb352d; x ^= x >> 15; x *= 0x846ca68b; return x ^ x >> 16; }

/* Ridge height noise: four octaves of linear value noise, 0..1023. x is in 1/16 units. */
static int ridge(int x, int seed) {
    int v = 0;
    for (int o = 0; o < 5; o++) {
        int cell = 4096 >> o, i = x / cell, f = (x % cell) * 256 / cell;
        int a = hash(i + seed * 977 + o * 131) & 1023, b = hash(i + 1 + seed * 977 + o * 131) & 1023;
        v += (a * (256 - f) + b * f) >> (9 + o);
    }
    return v;
}
void wallpaper_render(u32 *px, int w, int h, int k) {
    /* All shapes live in a 1024x768 design space scaled to the target. */
    for (int y = 0; y < h; y++) {
        int t = MIN(y * 768 / h * 1024 / 560, 1023) * 3, s = t >> 10, f = (t & 1023) >> 2, dy = y * 768 / h - P[k].gy;
        u32 a = P[k].sky[s], b = P[k].sky[s + 1];
        for (int x = 0; x < w; x++) {
            u32 n = hash(y * 4099 + x), c = 0;
            int dx = x * 1024 / w - P[k].gx, d2 = dx * dx + dy * dy;
            int g = 60 * 256 * 40 / (d2 / 8 + 60 * 40), disc = k == 0 ? 34 : k == 1 ? 26 : 22;
            for (int sh = 0; sh < 24; sh += 8) {       /* dithered, to hide banding */
                int p = (a >> sh & 255) * (256 - f) + (b >> sh & 255) * f, q = P[k].glow >> sh & 255;
                p += (q * 256 - p) / 256 * MIN(g, 200) / (k == 2 ? 3 : 1) * 1;
                c |= (u32)CLAMP((p + (int)(n >> sh & 255)) >> 8, 0, 255) << sh;
            }
            if (P[k].stars && y < h * 55 / 100 && hash(n) % (P[k].stars == 2 ? 700 : 1500) == 0)
                c = mix(c, 0xffffff, (60 + (n >> 24) * 3 / 4) * (h * 55 / 100 - y) / (h * 55 / 100));
            int e = disc * disc - d2;                  /* sun or moon, with a soft rim */
            if (e > 0) c = mix(c, P[k].glow, MIN(255, e * 5));
            px[y * w + x] = c;
        }
    }
    for (int l = 0; l < 5; l++) {
        u32 col = mix(P[k].haze, P[k].near, 30 + l * 56);
        int base = 470 + l * 62, amp = 210 - l * 22;
        for (int x = 0; x < w; x++) {
            int dx = x * 16384 / w, top = base * 256 - (ridge(dx * (3 + l) / 4 + 9000 * l, l + k * 7) - 330) * amp / 4;
            top = top * h / 768;                       /* 24.8 fixed point for a smooth edge */
            int y0 = top >> 8;
            for (int y = MAX(y0, 0); y < h; y++) {
                u32 c = mix(col, P[k].haze, MAX(0, 70 - l * 12) * MIN(y - y0, h / 4) / (h / 4));
                u32 *p = &px[y * w + x];
                *p = y == y0 ? mix(*p, c, 255 - (top & 255)) : c;
            }
        }
    }
}
