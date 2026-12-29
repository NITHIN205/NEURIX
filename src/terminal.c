/* Terminal window. The shell thread writes into a grid of cells; the desktop
 * thread notices the dirty lines and repaints them. */
#include "terminal.h"
#define PAD 10
#define CW (font_mono.g[0].adv)
#define CH (font_mono.height)
static const u32 pal[16] = { 0x4a556e, 0xe8806a, 0x8cc793, 0xf2c06a, 0x7fb0e6, 0xc39be0, 0x6fc7bf, 0xd8dde8,
                             0x7d8aa5, 0xf2a08e, 0xaee0b2, 0xf9d99b, 0xa7cdf5, 0xdcbdf2, 0x9ee3dc, 0xffffff };

static void mark(terminal *t, int a, int b) {
    u32 f = irq_save(); t->dlo = MIN(t->dlo, a); t->dhi = MAX(t->dhi, b); irq_restore(f); wm_wake();
}
static cell *row(terminal *t, int abs) { return t->line[abs % T_LINES]; }
static void wipe(terminal *t, int abs, int from) { cell *c = row(t, abs); for (int i = from; i < T_COLS; i++) c[i] = (cell){ ' ', 7 }; }
static void newline(terminal *t) {
    t->cc = 0;
    if (++t->cl > t->last) { wipe(t, t->cl, 0); t->last = t->cl; }
}
static void put(terminal *t, char c) {
    if (t->esc == 1) { t->esc = c == '[' ? 2 : 0; t->escn = 0; return; }
    if (t->esc == 2) {
        if (c >= '0' && c <= '9') { t->escn = t->escn * 10 + c - '0'; return; }
        if (c == 'm') { int n = t->escn; t->fg = n >= 30 && n < 38 ? n - 30 : n >= 90 && n < 98 ? n - 82 : 7; }
        t->esc = 0; return;
    }
    if (c == 27) t->esc = 1;
    else if (c == '\n') newline(t);
    else if (c == '\t') do put(t, ' '); while (t->cc % 8);
    else if ((u8)c >= 32) {
        if (t->cc >= t->cols) newline(t);
        row(t, t->cl)[t->cc++] = (cell){ c, t->fg };
    }
}
void term_write(terminal *t, const char *s, u32 n) {
    int a = t->cl;
    while (n--) put(t, *s++);
    mark(t, a, t->cl);
}
void term_puts(terminal *t, const char *s) { term_write(t, s, strlen(s)); }
void term_printf(terminal *t, const char *fmt, ...) {
    char b[512]; va_list ap; va_start(ap, fmt); int n = kvsnprintf(b, sizeof b, fmt, ap); va_end(ap); term_write(t, b, n);
}
void term_clear(terminal *t) { if (t->cc || t->cl != t->last) { t->cl = t->last; newline(t); } t->base = t->cl; t->scroll = 0; mark(t, 0, 0x7fffffff); }
void term_move(terminal *t, int l, int c) { t->cl = l; t->cc = c; }
void term_erase_below(terminal *t) {
    wipe(t, t->cl, t->cc);
    for (int l = t->cl + 1; l <= t->last; l++) wipe(t, l, 0);
    mark(t, t->cl, t->last);
}
int term_getkey(terminal *t) {
    u32 f = irq_save();
    while (t->kh == t->kt) thread_sleep(FOREVER);
    int k = t->keys[t->kt++ % COUNT(t->keys)];
    irq_restore(f); return k;
}

static int top_line(terminal *t) {
    int first = MAX(0, t->last - T_LINES + 1), top = MAX(t->base, t->last - t->rows + 1);
    t->scroll = CLAMP(t->scroll, 0, top - first);
    return top - t->scroll;
}
static void paint(window *w, rect c) {
    terminal *t = w->data; rect k = gfx_get_clip(); int top = top_line(t), x0 = c.x + PAD, y0 = c.y + PAD;
    int a = MAX(0, (k.y - y0) / CH), b = MIN(t->rows - 1, (k.y + k.h - y0) / CH);
    int ca = MAX(0, (k.x - x0) / CW - 1), cb = MIN(t->cols - 1, (k.x + k.w - x0) / CW + 1);
    for (int r = a; r <= b && top + r <= t->last; r++) {
        cell *l = row(t, top + r);
        for (int i = ca; i <= cb; i++) if (l[i].ch != ' ' && l[i].ch) gfx_char(&font_mono, x0 + i * CW, y0 + r * CH, l[i].ch, pal[l[i].fg & 15]);
    }
    int cr = t->seen_cl - top, cc = MIN(t->seen_cc, t->cols - 1), x = x0 + cc * CW, y = y0 + cr * CH;
    if (cr >= 0 && cr < t->rows) {
        if (!win_focused(w)) { gfx_fill(x, y, CW, 1, C_DIM); gfx_fill(x, y + CH - 1, CW, 1, C_DIM); gfx_fill(x, y, 1, CH, C_DIM); gfx_fill(x + CW - 1, y, 1, CH, C_DIM); }
        else if (t->blink % 64 < 36) { gfx_fill(x, y, CW, CH, ACCENT); char ch = row(t, t->seen_cl)[cc].ch; if (ch > ' ') gfx_char(&font_mono, x, y, ch, 0x141925); }
    }
    int first = MAX(0, t->last - T_LINES + 1), total = t->last - first + 1;       /* scroll bar */
    if (t->scroll) {
        int h = c.h - 16, bh = MAX(24, h * t->rows / total);
        gfx_round(c.x + c.w - 8, c.y + 6 + (h - bh) * (top - first) / MAX(1, total - t->rows), 4, bh, 2, R_ALL, C_DIM, 160);
    }
}
static void dirty_lines(window *w, int a, int b, int top) {
    terminal *t = w->data; rect c = win_content(w);
    a = MAX(a - top, 0); b = MIN(b - top, t->rows - 1);
    if (a <= b) wm_invalidate((rect){ c.x, c.y + PAD + a * CH, c.w, (b - a + 1) * CH });
}
static void tick(window *w) {
    terminal *t = w->data;
    if (!thread_alive(t->thread)) { win_close(w); return; }       /* 'exit' was typed */
    u32 f = irq_save(); int a = t->dlo, b = t->dhi; t->dlo = 0x7fffffff; t->dhi = -1; irq_restore(f);
    int top = top_line(t), was = t->blink % 64 < 36, foc = win_focused(w);
    if (t->cl != t->seen_cl || t->cc != t->seen_cc) {
        t->blink = 0; dirty_lines(w, t->seen_cl, t->seen_cl, top);
        t->seen_cl = t->cl; t->seen_cc = t->cc; dirty_lines(w, t->cl, t->cl, top);
    } else t->blink++;
    if ((foc && was != (t->blink % 64 < 36)) || foc != t->seen_focus) dirty_lines(w, t->cl, t->cl, top);
    t->seen_focus = foc;
    if (top != t->seen_top) { t->seen_top = top; win_redraw(w); }
    else if (a <= b) dirty_lines(w, a, b, top);
}
static void key(window *w, event *e) {
    terminal *t = w->data; int page = MAX(1, t->rows - 2);
    if (e->key == K_PGUP) { t->scroll += page; return; }
    if (e->key == K_PGDN) { t->scroll = MAX(0, t->scroll - page); return; }
    if (e->key == K_SUPER || (e->mods & MOD_ALT)) return;
    t->scroll = 0;
    if (e->key == 3) { t->intr = 1; if (t->busy) return; }
    if (t->kh - t->kt < COUNT(t->keys)) t->keys[t->kh++ % COUNT(t->keys)] = e->key;
    thread_wake(t->thread);
}
static void mouse(window *w, int type, int x, int y, int dz) {
    (void)x; (void)y; terminal *t = w->data;
    if (type == M_WHEEL) t->scroll = MAX(0, t->scroll - dz * 3);
}
static void resized(window *w) {
    terminal *t = w->data; rect c = win_content(w);
    t->cols = CLAMP((c.w - 2 * PAD) / CW, 20, T_COLS); t->rows = CLAMP((c.h - 2 * PAD) / CH, 3, T_LINES / 2);
}
static void closed(window *w) { terminal *t = w->data; thread_kill(t->thread); kfree(t); }

void terminal_open(void) {
    terminal *t = kmalloc_try(sizeof *t);
    if (!t) return;
    window *w = win_new(APP_TERMINAL, "Terminal", 80 * CW + 2 * PAD, 24 * CH + 2 * PAD + TITLE_H);
    if (!w) { kfree(t); return; }
    w->data = t; w->paint = paint; w->tick = tick; w->key = key; w->mouse = mouse; w->resized = resized; w->close = closed;
    w->bg = 0x141925; w->min_w = 40 * CW; w->min_h = 10 * CH;
    t->win = w; t->fg = 7; t->dlo = 0x7fffffff; t->dhi = -1; wipe(t, 0, 0);
    resized(w);
    t->thread = thread_new("shell", shell_main, t, 0);
}
