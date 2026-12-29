/* Software renderer. Everything is drawn into a back buffer, clipped to one
 * rectangle at a time, then copied to the screen. */
#include "gfx.h"

int scr_w, scr_h; u32 *backbuf;
static u8 *fb; static u32 fb_pitch; static int fb_bpp;
static rect clip;
#define MAXR 16
static u8 cov[MAXR + 1][MAXR][MAXR];                   /* antialiased corner masks by radius */
#define BLUR 26
static u8 soft[2 * BLUR];                              /* shadow edge profile */

rect rect_and(rect a, rect b) {
    int x = MAX(a.x, b.x), y = MAX(a.y, b.y), r = MIN(a.x + a.w, b.x + b.w), d = MIN(a.y + a.h, b.y + b.h);
    return (rect){ x, y, MAX(0, r - x), MAX(0, d - y) };
}
rect rect_or(rect a, rect b) {
    if (!a.w || !a.h) return b;
    if (!b.w || !b.h) return a;
    int x = MIN(a.x, b.x), y = MIN(a.y, b.y);
    return (rect){ x, y, MAX(a.x + a.w, b.x + b.w) - x, MAX(a.y + a.h, b.y + b.h) - y };
}
void gfx_init(u32 addr, u32 pitch, int w, int h, int bpp) {
    fb = (u8 *)addr; fb_pitch = pitch; fb_bpp = bpp; scr_w = w; scr_h = h;
    for (int r = 1; r <= MAXR; r++)
        for (int y = 0; y < r; y++) for (int x = 0; x < r; x++) {
            int n = 0;                                 /* 8x8 samples against the circle */
            for (int s = 0; s < 64; s++) {
                int dx = 16 * r - (16 * x + 2 * (s & 7) + 1), dy = 16 * r - (16 * y + 2 * (s >> 3) + 1);
                n += dx * dx + dy * dy <= 256 * r * r;
            }
            cov[r][y][x] = MIN(255, n * 4);
        }
    for (int i = 0; i < 2 * BLUR; i++) { int t = i * 256 / (2 * BLUR - 1); soft[i] = MIN(255, (t * t >> 8) * (768 - 2 * t) >> 8); }
    backbuf = kmalloc(w * h * 4);
    clip = (rect){ 0, 0, w, h };
}
void gfx_clip(rect r) { clip = rect_and(r, (rect){ 0, 0, scr_w, scr_h }); }
rect gfx_get_clip(void) { return clip; }

void gfx_flush(rect r) {
    r = rect_and(r, (rect){ 0, 0, scr_w, scr_h });
    for (int y = r.y; y < r.y + r.h; y++) {
        u32 *s = backbuf + y * scr_w + r.x;
        if (fb_bpp == 32) memcpy(fb + y * fb_pitch + r.x * 4, s, r.w * 4);
        else { u8 *d = fb + y * fb_pitch + r.x * 3; for (int i = 0; i < r.w; i++, d += 3) { d[0] = s[i]; d[1] = s[i] >> 8; d[2] = s[i] >> 16; } }
    }
}
void gfx_fill_a(int x, int y, int w, int h, u32 c, int a) {
    rect r = rect_and((rect){ x, y, w, h }, clip);
    for (int j = 0; j < r.h; j++) {
        u32 *p = backbuf + (r.y + j) * scr_w + r.x;
        if (a >= 255) for (int i = 0; i < r.w; i++) p[i] = c;
        else for (int i = 0; i < r.w; i++) p[i] = mix(p[i], c, a);
    }
}
void gfx_fill(int x, int y, int w, int h, u32 c) { gfx_fill_a(x, y, w, h, c, 255); }

void gfx_round(int x, int y, int w, int h, int r, int corners, u32 c, int a) {
    r = MIN(MIN(r, MAXR), MIN(w, h) / 2);
    if (r <= 0) { gfx_fill_a(x, y, w, h, c, a); return; }
    int top = corners & R_TOP ? r : 0, bot = corners & R_BOTTOM ? r : 0;
    gfx_fill_a(x, y + top, w, h - top - bot, c, a);
    for (int e = 0; e < 2; e++) {
        if (!(e ? bot : top)) continue;
        for (int j = 0; j < r; j++) {
            int py = e ? y + h - 1 - j : y + j;
            if (py < clip.y || py >= clip.y + clip.h) continue;
            gfx_fill_a(x + r, py, w - 2 * r, 1, c, a);
            u32 *row = backbuf + py * scr_w;
            for (int i = 0; i < r; i++) {
                int v = cov[r][j][i] * a / 255, l = x + i, q = x + w - 1 - i;
                if (l >= clip.x && l < clip.x + clip.w) row[l] = mix(row[l], c, v);
                if (q >= clip.x && q < clip.x + clip.w) row[q] = mix(row[q], c, v);
            }
        }
    }
}
/* A blurred rectangle is separable, so the shadow is one edge profile per axis. */
static int edge(int p, int len) {
    int d = MIN(p, len - 1 - p) + BLUR;
    return d < 0 ? 0 : d >= 2 * BLUR ? 255 : soft[d];
}
void gfx_shadow(rect w) {
    rect s = { w.x, w.y + 8, w.w, w.h }, r = rect_and((rect){ s.x - BLUR, s.y - BLUR, s.w + 2 * BLUR, s.h + 2 * BLUR }, clip);
    for (int y = r.y; y < r.y + r.h; y++) {
        int ay = edge(y - s.y, s.h) * 120 >> 8, in = y >= w.y + 12 && y < w.y + w.h - 12;
        u32 *row = backbuf + y * scr_w;
        for (int x = r.x; x < r.x + r.w; x++) {
            if (in && x >= w.x && x < w.x + w.w) { x = w.x + w.w - 1; continue; }   /* hidden by the window */
            row[x] = mix(row[x], 0x05070c, ay * edge(x - s.x, s.w) >> 8);
        }
    }
}
void gfx_image(int x, int y, const u32 *px, int w, int h) {
    rect r = rect_and((rect){ x, y, w, h }, clip);
    for (int j = r.y; r.w && j < r.y + r.h; j++) memcpy(backbuf + j * scr_w + r.x, px + (j - y) * w + r.x - x, r.w * 4);
}
void gfx_icon(int x, int y, const icon *ic) {
    rect r = rect_and((rect){ x, y, ic->w, ic->h }, clip);
    for (int j = r.y; j < r.y + r.h; j++) {
        const u32 *s = ic->px + (j - y) * ic->w - x; u32 *d = backbuf + j * scr_w;
        for (int i = r.x; i < r.x + r.w; i++) if (s[i] >> 24) d[i] = mix(d[i], s[i], s[i] >> 24);
    }
}
int gfx_char(const font *f, int x, int y, char ch, u32 c) {
    u8 k = (u8)ch; if (k < 32 || k > 127) k = '?';
    const glyph *g = &f->g[k - 32];
    rect r = rect_and((rect){ x + g->x, y + g->y, g->w, g->h }, clip);
    for (int j = r.y; r.w && j < r.y + r.h; j++) {
        const u8 *s = f->px + g->off + (j - y - g->y) * g->w - x - g->x; u32 *d = backbuf + j * scr_w;
        for (int i = r.x; i < r.x + r.w; i++) if (s[i]) d[i] = mix(d[i], c, s[i]);
    }
    return g->adv;
}
int gfx_text(const font *f, int x, int y, const char *s, u32 c) { while (*s) x += gfx_char(f, x, y, *s++, c); return x; }
int gfx_text_w(const font *f, const char *s) {
    int w = 0; for (; *s; s++) w += f->g[((u8)*s < 32 || (u8)*s > 127 ? '?' : *s) - 32].adv; return w;
}
void gfx_text_fit(const font *f, int x, int y, int maxw, const char *s, u32 c) {
    if (gfx_text_w(f, s) <= maxw) { gfx_text(f, x, y, s, c); return; }
    int dots = gfx_text_w(f, "..."), end = x + maxw - dots;
    while (*s && x + f->g[(u8)*s - 32].adv <= end) x += gfx_char(f, x, y, *s++, c);
    gfx_text(f, x, y, "...", c);
}
