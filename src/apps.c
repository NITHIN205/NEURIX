/* System Monitor, Settings and About. */
#include "wm.h"
#define T(f, x, y, c, ...) do { char s_[96]; ksnprintf(s_, sizeof s_, __VA_ARGS__); gfx_text(f, x, y, s_, c); } while (0)

/* ---- System Monitor ---- */
typedef struct { u32 last; int scroll; } monitor;
static void mon_paint(window *w, rect c) {
    int x = c.x + 20, y = c.y + 16, W = c.w - 40, gh = 110; monitor *m = w->data; char s[64];
    gfx_text(&font_bold, x, y, "Processor", C_TEXT);
    ksnprintf(s, sizeof s, "%d%%", (cpu_permille + 5) / 10); gfx_text(&font_bold, x + W - gfx_text_w(&font_bold, s), y, s, ACCENT);
    y += 24;
    gfx_round(x, y, W, gh, 6, R_ALL, 0x141925, 255);
    for (int i = 1; i < 4; i++) gfx_fill(x, y + gh * i / 4, W, 1, 0x242c3e);
    int n = COUNT(cpu_history), prev = -1;
    for (int i = 0; i < W - 4; i++) {                  /* one column per pixel, joined into a line */
        int p = i * (n - 1) * 256 / (W - 5), k = p >> 8, f = p & 255;
        int v = (cpu_history[k] * (256 - f) + cpu_history[MIN(k + 1, n - 1)] * f) >> 8, yy = y + gh - 4 - v * (gh - 10) / 1000;
        if (prev < 0) prev = yy;
        gfx_fill_a(x + 2 + i, yy, 1, y + gh - 2 - yy, ACCENT, 46);
        gfx_fill(x + 2 + i, MIN(prev, yy), 1, MAX(2, MAX(prev, yy) - MIN(prev, yy) + 1), ACCENT); prev = yy;
    }
    y += gh + 6; gfx_text(&font_small, x, y, "2 minutes ago", C_DIM); gfx_text(&font_small, x + W - gfx_text_w(&font_small, "now"), y, "now", C_DIM);
    y += 28;
    gfx_text(&font_bold, x, y, "Memory", C_TEXT);
    ksnprintf(s, sizeof s, "%d.%d of %d MB", heap_used >> 20, (heap_used >> 10 & 1023) * 10 / 1024, heap_total >> 20);
    gfx_text(&font_ui, x + W - gfx_text_w(&font_ui, s), y, s, C_DIM);
    y += 23; gfx_round(x, y, W, 8, 4, R_ALL, 0x141925, 255);
    gfx_round(x, y, MAX(8, (int)((heap_used >> 10) * W / (heap_total >> 10))), 8, 4, R_ALL, ACCENT, 255);
    y += 26;
    int c1 = x + W - 150, c2 = x + W;
    gfx_text(&font_small, x, y, "ID", C_DIM); gfx_text(&font_small, x + 44, y, "Thread", C_DIM); gfx_text(&font_small, c1, y, "State", C_DIM);
    gfx_text(&font_small, c2 - gfx_text_w(&font_small, "CPU"), y, "CPU", C_DIM);
    y += 19; gfx_fill(x, y, W, 1, C_LINE); y += 5;
    int rows = (c.y + c.h - 10 - y) / 23, cnt = 0, r = 0;
    for (int i = 0; i < MAX_THREADS; i++) cnt += threads[i].state == T_READY || threads[i].state == T_SLEEP;
    m->scroll = CLAMP(m->scroll, 0, MAX(0, cnt - rows));
    for (int i = 0; i < MAX_THREADS; i++) {
        thread t = threads[i];
        if (t.state != T_READY && t.state != T_SLEEP) continue;
        int k = r++ - m->scroll; if (k < 0 || k >= rows) continue;
        int yy = y + k * 23;
        T(&font_ui, x, yy, C_DIM, "%d", t.id); gfx_text(&font_ui, x + 44, yy, t.name, C_TEXT);
        gfx_text(&font_ui, c1, yy, t.state == T_READY ? "Running" : "Waiting", C_DIM);
        ksnprintf(s, sizeof s, "%d.%d%%", t.permille / 10, t.permille % 10); gfx_text(&font_ui, c2 - gfx_text_w(&font_ui, s), yy, s, C_TEXT);
    }
}
static void mon_tick(window *w) { monitor *m = w->data; if (now_ms() - m->last >= 1000) { m->last = now_ms(); win_redraw(w); } }
static void mon_mouse(window *w, int type, int x, int y, int dz) { (void)x; (void)y; if (type == M_WHEEL) { ((monitor *)w->data)->scroll += dz; win_redraw(w); } }
static void free_data(window *w) { kfree(w->data); }
void monitor_open(void) {
    if (win_find(APP_MONITOR)) return;
    monitor *m = kmalloc_try(sizeof *m); if (!m) return;
    window *w = win_new(APP_MONITOR, "System Monitor", 460, 480); if (!w) { kfree(m); return; }
    w->data = m; w->paint = mon_paint; w->tick = mon_tick; w->mouse = mon_mouse; w->close = free_data; w->min_w = 360; w->min_h = 360;
}

/* ---- Settings ---- */
#define TW 144
#define TH 92
typedef struct { u32 thumb[WALLPAPERS][TW * TH]; int hover; } settings_ui;
static rect hit(int i) {                               /* 0-2 wallpapers, 3-7 accents, 8 clock switch */
    if (i < 3) return (rect){ 22 + i * (TW + 18), 50, TW, TH };
    if (i < 8) return (rect){ 22 + (i - 3) * 46, 224, 32, 32 };
    return (rect){ 22 + 3 * TW + 36 - 46, 290, 46, 26 };
}
static void set_paint(window *w, rect c) {
    settings_ui *u = w->data; int x = c.x, y = c.y;
    gfx_text(&font_bold, x + 22, y + 20, "Wallpaper", C_TEXT);
    for (int i = 0; i < WALLPAPERS; i++) {
        rect h = hit(i); int on = settings.wallpaper == i, b = on ? 3 : u->hover == i ? 2 : 0;
        if (b) gfx_round(x + h.x - b - 1, y + h.y - b - 1, h.w + 2 * b + 2, h.h + 2 * b + 2, 5, R_ALL, on ? ACCENT : C_LINE, 255);
        gfx_image(x + h.x, y + h.y, u->thumb[i], TW, TH);
        gfx_text(&font_ui, x + h.x, y + h.y + h.h + 9, wallpaper_names[i], on ? C_TEXT : C_DIM);
    }
    gfx_text(&font_bold, x + 22, y + 194, "Accent colour", C_TEXT);
    for (int i = 0; i < ACCENTS; i++) {
        rect h = hit(3 + i);
        if (settings.accent == i) { gfx_round(x + h.x - 4, y + h.y - 4, 40, 40, 16, R_ALL, C_TEXT, 255); gfx_round(x + h.x - 2, y + h.y - 2, 36, 36, 16, R_ALL, C_BG, 255); }
        else if (u->hover == 3 + i) gfx_round(x + h.x - 3, y + h.y - 3, 38, 38, 16, R_ALL, C_LINE, 255);
        gfx_round(x + h.x, y + h.y, 32, 32, 16, R_ALL, accents[i], 255);
    }
    rect h = hit(8);
    gfx_text(&font_bold, x + 22, y + 284, "12-hour clock", C_TEXT); gfx_text(&font_small, x + 22, y + 304, "Show the time as 7:30 PM instead of 19:30", C_DIM);
    gfx_round(x + h.x, y + h.y, h.w, h.h, 13, R_ALL, settings.clock12 ? ACCENT : C_LINE, 255);
    gfx_round(x + h.x + (settings.clock12 ? 23 : 3), y + h.y + 3, 20, 20, 10, R_ALL, settings.clock12 ? 0x141925 : C_TEXT, 255);
}
static void set_mouse(window *w, int type, int x, int y, int dz) {
    (void)dz; settings_ui *u = w->data; int at = -1;
    for (int i = 0; i < 9; i++) if (inside(hit(i), x, y)) at = i;
    if (at != u->hover) { u->hover = at; win_redraw(w); }
    if (type != M_DOWN || at < 0) return;
    if (at < 3) { if (at != settings.wallpaper) wm_set_wallpaper(at); }
    else { if (at < 8) settings.accent = at - 3; else settings.clock12 ^= 1; wm_invalidate((rect){ 0, 0, scr_w, scr_h }); }
}
void settings_open(void) {
    if (win_find(APP_SETTINGS)) return;
    settings_ui *u = kmalloc_try(sizeof *u); if (!u) return;
    for (int i = 0; i < WALLPAPERS; i++) wallpaper_render(u->thumb[i], TW, TH, i);
    window *w = win_new(APP_SETTINGS, "Settings", 44 + 3 * TW + 36, TITLE_H + 344); if (!w) { kfree(u); return; }
    u->hover = -1; w->data = u; w->paint = set_paint; w->mouse = set_mouse; w->close = free_data; w->fixed = 1;
}

/* ---- About ---- */
static char cpu[52];
static void about_paint(window *w, rect c) {
    (void)w; int x = c.x + 26, y = c.y + 22; u32 s = now_ms() / 1000;
    gfx_icon(x - 6, y - 6, &ico_logo);
    gfx_text(&font_title, x + 108, y + 14, OS_NAME, C_TEXT); gfx_text(&font_ui, x + 108, y + 50, "Version " OS_VERSION ", built " __DATE__, C_DIM);
    y += 108;
    static const char *k[] = { "Processor", "Memory", "Display", "Kernel", "Uptime" };
    for (int i = 0; i < 5; i++, y += 27) {
        gfx_text(&font_ui, x, y, k[i], C_DIM); int v = x + 108;
        if (i == 0) gfx_text_fit(&font_ui, v, y, c.x + c.w - 20 - v, cpu, C_TEXT);
        if (i == 1) T(&font_ui, v, y, C_TEXT, "%d MB", (ram_kb + 1024) / 1024);
        if (i == 2) T(&font_ui, v, y, C_TEXT, "%d x %d", scr_w, scr_h);
        if (i == 3) gfx_text(&font_ui, v, y, "32-bit x86, written from scratch in C", C_TEXT);
        if (i == 4) T(&font_ui, v, y, C_TEXT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
    }
}
static void about_tick(window *w) { static u32 last; if (now_ms() / 1000 != last) { last = now_ms() / 1000; rect c = win_content(w); wm_invalidate((rect){ c.x, c.y + 235, c.w, 30 }); } }
void about_open(void) {
    if (win_find(APP_ABOUT)) return;
    cpu_brand(cpu, sizeof cpu);
    window *w = win_new(APP_ABOUT, "About", 440, TITLE_H + 284); if (!w) return;
    w->paint = about_paint; w->tick = about_tick; w->fixed = 1;
}
