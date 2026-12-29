/* The desktop: window manager, taskbar, launcher and compositor.
 * Only damaged rectangles are redrawn, bottom layer to top. */
#include "wm.h"

const u32 accents[ACCENTS] = { 0xf2a65a, 0x6fc7bf, 0x7fb0e6, 0xe58fb0, 0xa8cf7a };
struct settings settings;
datetime clock_now;
const app_info apps[APP_COUNT] = {
    { "Terminal", "Command shell", &ico_terminal, &ico_terminal_s, terminal_open },
    { "System Monitor", "CPU, memory and threads", &ico_monitor, &ico_monitor_s, monitor_open },
    { "Settings", "Wallpaper, colour and clock", &ico_settings, &ico_settings_s, settings_open },
    { "About", "This computer", &ico_about, &ico_about_s, about_open },
};
#define MAX_WIN 16
#define ABS_NEAR(a, b) ((a) - (b) < 5 && (b) - (a) < 5)
static window *wins[MAX_WIN], *order[MAX_WIN];         /* z-order (last is on top) and taskbar order */
static int nwin;
static u32 *wall;
static int mx, my, buttons, menu_open, menu_sel = -1;
static const icon *cursor = &cur_arrow;
static rect dirty[24]; static int ndirty;
static volatile int open_req[APP_COUNT], farewell;

/* ---- damage tracking ---- */
void wm_invalidate(rect r) {
    r = rect_and(r, (rect){ 0, 0, scr_w, scr_h });
    if (!r.w || !r.h) return;
    for (int i = 0; i < ndirty; i++) {
        rect o = rect_and(r, dirty[i]);
        if (o.w && o.h) { r = rect_or(r, dirty[i]); dirty[i] = dirty[--ndirty]; i = -1; }   /* merge overlaps */
    }
    if (ndirty == COUNT(dirty)) { for (int i = 0; i < ndirty; i++) r = rect_or(r, dirty[i]); ndirty = 0; }
    dirty[ndirty++] = r;
}
static void inval_all(void) { wm_invalidate((rect){ 0, 0, scr_w, scr_h }); }
static rect grow(rect r) { return (rect){ r.x - 28, r.y - 20, r.w + 56, r.h + 58 }; }      /* shadow included */
static rect taskbar(void) { return (rect){ 0, scr_h - TASK_H, scr_w, TASK_H }; }
static void inval_win(window *w) { if (!w->minimized) wm_invalidate(grow(w->r)); }
void wm_wake(void) { thread_wake(event_thread); }
void wm_request_open(int app) { open_req[app] = 1; wm_wake(); }
void wm_set_wallpaper(int k) { settings.wallpaper = k; wallpaper_render(wall, scr_w, scr_h, k); inval_all(); }

/* ---- windows ---- */
rect win_content(window *w) { return (rect){ w->r.x, w->r.y + TITLE_H, w->r.w, w->r.h - TITLE_H }; }
static window *top_win(void) { return nwin && !wins[nwin - 1]->minimized ? wins[nwin - 1] : NULL; }
int  win_focused(window *w) { return w == top_win(); }
void win_redraw(window *w) { if (!w->minimized) wm_invalidate(win_content(w)); }

static void raise(window *w) {
    window *old = top_win(); int i = 0;
    while (wins[i] != w) i++;
    for (; i < nwin - 1; i++) wins[i] = wins[i + 1];
    wins[nwin - 1] = w; w->minimized = 0;
    if (old && old != w) inval_win(old);
    inval_win(w); wm_invalidate(taskbar());
}
static void minimize(window *w) {                      /* minimized windows sink to the bottom */
    inval_win(w); w->minimized = 1;
    int i = 0; while (wins[i] != w) i++;
    for (; i > 0; i--) wins[i] = wins[i - 1];
    wins[0] = w;
    if (top_win()) inval_win(top_win());
    wm_invalidate(taskbar());
}
static void set_rect(window *w, rect r) {
    inval_win(w); w->r = r; inval_win(w);
    if (w->resized) w->resized(w);
}
static void toggle_max(window *w) {
    if (w->fixed) return;
    if (!w->maximized) { w->saved = w->r; w->maximized = 1; set_rect(w, (rect){ 0, 0, scr_w, scr_h - TASK_H }); }
    else { w->maximized = 0; set_rect(w, w->saved); }
}
window *win_new(int app, const char *title, int w, int h) {
    if (nwin == MAX_WIN) return NULL;
    window *n = kmalloc_try(sizeof *n);
    if (!n) return NULL;
    static int cascade;
    w = MIN(w, scr_w - 40); h = MIN(h, scr_h - TASK_H - 40);
    int off = (cascade++ % 6) * 30 - 60;
    n->r = (rect){ CLAMP((scr_w - w) / 2 + off + 40, 0, scr_w - w), CLAMP((scr_h - TASK_H - h) / 2 + off, 0, scr_h - TASK_H - h), w, h };
    n->app = app; n->bg = C_BG; n->min_w = 280; n->min_h = 180;
    strlcpy(n->title, title, sizeof n->title);
    order[nwin] = n; wins[nwin++] = n;
    if (nwin > 1) inval_win(wins[nwin - 2]);
    raise(n);
    return n;
}
window *win_find(int app) {
    for (int i = 0; i < nwin; i++) if (wins[i]->app == app) { raise(wins[i]); return wins[nwin - 1]; }
    return NULL;
}
static void drop_grab(window *w);
void win_close(window *w) {
    inval_win(w); drop_grab(w);
    if (w->close) w->close(w);
    int k = 0; for (int i = 0; i < nwin; i++) if (wins[i] != w) wins[k++] = wins[i];
    k = 0; for (int i = 0; i < nwin; i++) if (order[i] != w) order[k++] = order[i];
    nwin--; kfree(w);
    if (top_win()) inval_win(top_win());
    wm_invalidate(taskbar());
}

/* ---- layout shared by painting and hit testing ---- */
static rect win_button(window *w, int i) {
    if (w->fixed && i) i = i == 1 ? 9 : 1;             /* no maximize button: close the gap */
    if (i == 9) return (rect){ 0, 0, 0, 0 };
    return (rect){ w->r.x + w->r.w - 34 * (i + 1) - 4, w->r.y + 4, 32, TITLE_H - 8 };
}   /* 0 close, 1 max, 2 min */
static rect start_btn(void) { return (rect){ 8, scr_h - TASK_H + 5, 44, TASK_H - 10 }; }
static rect task_btn(int i) { int w = MIN(168, (scr_w - 62 - 110) / MAX(nwin, 1)); return (rect){ 60 + i * w, scr_h - TASK_H + 5, w - 6, TASK_H - 10 }; }
#define MENU_ROWS (APP_COUNT + 2)
static rect menu_rect(void) { int h = 16 + APP_COUNT * 52 + 13 + 44; return (rect){ 8, scr_h - TASK_H - h - 8, 292, h }; }
static rect menu_row(int i) {
    rect m = menu_rect();
    if (i < APP_COUNT) return (rect){ m.x + 8, m.y + 8 + i * 52, m.w - 16, 50 };
    int w = (m.w - 22) / 2; i -= APP_COUNT;
    return (rect){ m.x + 8 + i * (w + 6), m.y + m.h - 46, w, 38 };
}
static rect desk_icon(int i) { return (rect){ 16, 20 + i * 98, 100, 90 }; }

static int hover_btn = -1, hover_task = -1, hover_icon = -1, sel_icon = -1; static window *hover_win;
static u32 over(rect r) { return inside(r, mx, my); }

/* ---- painting ---- */
static void paint_window(window *w) {
    rect r = w->r; int foc = win_focused(w), rad = w->maximized ? 0 : RADIUS;
    if (!w->maximized) { gfx_shadow(r); gfx_round(r.x - 1, r.y - 1, r.w + 2, r.h + 2, RADIUS + 1, R_ALL, 0x0b0e16, 150); }
    gfx_round(r.x, r.y, r.w, TITLE_H, rad, R_TOP, foc ? C_BAR : 0x1e2433, 255);
    gfx_round(r.x, r.y + TITLE_H, r.w, r.h - TITLE_H, rad, R_BOTTOM, w->bg, 255);
    gfx_icon(r.x + 9, r.y + 6, apps[w->app].small);
    gfx_text_fit(&font_bold, r.x + 39, r.y + (TITLE_H - font_bold.height) / 2, r.w - 39 - 114, w->title, foc ? C_TEXT : C_DIM);
    for (int i = 0; i < 3; i++) {
        rect b = win_button(w, i);
        if (i == 1 && w->fixed) continue;
        if (hover_win == w && hover_btn == i) gfx_round(b.x, b.y, b.w, b.h, 6, R_ALL, i ? C_LINE : C_RED, 255);
        gfx_icon(b.x + 8, b.y + 5, i == 0 ? &gl_close : i == 2 ? &gl_min : w->maximized ? &gl_restore : &gl_max);
    }
    rect save = gfx_get_clip(), c = win_content(w);
    gfx_clip(rect_and(save, c));
    if (gfx_get_clip().w && gfx_get_clip().h) w->paint(w, c);
    gfx_clip(save);
}
static void paint_taskbar(void) {
    rect t = taskbar(); static const char *mon[] = { "Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec" };
    static const char *day[] = { "Sun","Mon","Tue","Wed","Thu","Fri","Sat" }; char s[32];
    gfx_fill_a(t.x, t.y, t.w, t.h, 0x141925, 232);
    rect b = start_btn();
    if (menu_open || over(b)) gfx_round(b.x, b.y, b.w, b.h, 8, R_ALL, C_RAISE, 255);
    gfx_icon(b.x + 9, b.y + 5, &ico_logo_s);
    for (int i = 0; i < nwin; i++) {
        window *w = order[i]; b = task_btn(i);
        if (win_focused(w) || hover_task == i) gfx_round(b.x, b.y, b.w, b.h, 8, R_ALL, win_focused(w) ? C_RAISE : C_BAR, 255);
        gfx_icon(b.x + 8, b.y + 7, apps[w->app].small);
        if (b.w > 70) gfx_text_fit(&font_ui, b.x + 38, b.y + (b.h - font_ui.height) / 2, b.w - 46, w->title, w->minimized ? C_DIM : C_TEXT);
        if (win_focused(w)) gfx_round(b.x + 8, b.y + b.h - 3, 22, 3, 1, R_ALL, ACCENT, 255);
    }
    datetime d = clock_now;
    if (settings.clock12) ksnprintf(s, sizeof s, "%d:%02d %s", (d.hour + 11) % 12 + 1, d.min, d.hour < 12 ? "AM" : "PM");
    else ksnprintf(s, sizeof s, "%02d:%02d", d.hour, d.min);
    gfx_text(&font_bold, scr_w - 14 - gfx_text_w(&font_bold, s), t.y + 7, s, C_TEXT);
    if (d.day) { ksnprintf(s, sizeof s, "%s %d %s", day[d.wday], d.day, mon[d.mon - 1]); gfx_text(&font_small, scr_w - 14 - gfx_text_w(&font_small, s), t.y + 25, s, C_DIM); }
}
static void paint_menu(void) {
    rect m = menu_rect();
    gfx_shadow(m); gfx_round(m.x, m.y, m.w, m.h, 12, R_ALL, C_BG, 255);
    for (int i = 0; i < MENU_ROWS; i++) {
        rect r = menu_row(i);
        if (menu_sel == i) gfx_round(r.x, r.y, r.w, r.h, 8, R_ALL, C_RAISE, 255);
        if (i < APP_COUNT) {
            gfx_icon(r.x + 12, r.y + 14, apps[i].small);
            gfx_text(&font_bold, r.x + 48, r.y + 8, apps[i].name, C_TEXT); gfx_text(&font_small, r.x + 48, r.y + 27, apps[i].about, C_DIM);
        } else {
            gfx_icon(r.x + 12, r.y + 11, i == APP_COUNT ? &gl_restart : &gl_power);
            gfx_text(&font_ui, r.x + 36, r.y + (r.h - font_ui.height) / 2, i == APP_COUNT ? "Restart" : "Shut down", C_TEXT);
        }
    }
    gfx_fill(m.x + 16, m.y + m.h - 54, m.w - 32, 1, C_LINE);
}
static void paint_desk_icon(int i) {
    rect r = desk_icon(i); int w = gfx_text_w(&font_bold, apps[i].name), x = r.x + (r.w - w) / 2, y = r.y + 64;
    if (sel_icon == i || hover_icon == i) gfx_round(r.x, r.y, r.w, r.h, 10, R_ALL, 0xffffff, sel_icon == i ? 56 : 28);
    gfx_icon(r.x + (r.w - 48) / 2, r.y + 10, apps[i].big);
    gfx_text(&font_bold, x + 1, y + 1, apps[i].name, 0x0b0e16); gfx_text(&font_bold, x, y, apps[i].name, 0xffffff);
}
static void compose(rect r) {
    gfx_clip(r);
    int from = -1;                                     /* start at the topmost window that hides everything below */
    for (int i = nwin - 1; i >= 0 && from < 0; i--) {
        rect o = wins[i]->r; if (wins[i]->minimized) break;
        if (!wins[i]->maximized) o = (rect){ o.x, o.y + 12, o.w, o.h - 24 };
        if (r.x >= o.x && r.y >= o.y && r.x + r.w <= o.x + o.w && r.y + r.h <= o.y + o.h) from = i;
    }
    if (from < 0) {
        gfx_image(0, 0, wall, scr_w, scr_h);
        for (int i = 0; i < APP_COUNT; i++) { rect k = rect_and(r, desk_icon(i)); if (k.w && k.h) paint_desk_icon(i); }
    }
    for (int i = MAX(from, 0); i < nwin; i++) { rect k = rect_and(r, grow(wins[i]->r)); if (!wins[i]->minimized && k.w && k.h) paint_window(wins[i]); }
    if (r.y + r.h > scr_h - TASK_H) paint_taskbar();
    if (menu_open) paint_menu();
    if (farewell) {
        const char *s = "It is now safe to turn off this computer.";
        gfx_fill(0, 0, scr_w, scr_h, 0x141925); gfx_text(&font_title, (scr_w - gfx_text_w(&font_title, s)) / 2, scr_h / 2 - 16, s, C_TEXT);
    } else gfx_icon(mx - (cursor == &cur_arrow ? 2 : 12), my - (cursor == &cur_arrow ? 2 : 12), cursor);
    gfx_flush(r);
}

/* ---- input ---- */
enum { G_NONE, G_MOVE, G_SIZE, G_CONTENT };
static int grab, edges, gx, gy; static window *gwin; static rect gr;
static void drop_grab(window *w) { if (gwin == w) { grab = G_NONE; gwin = NULL; } if (hover_win == w) { hover_win = NULL; hover_btn = -1; } }

static void shutdown(int restart) {
    if (restart) reboot();
    poweroff(); farewell = 1; inval_all();
}
static void menu_toggle(int on) { menu_open = on; menu_sel = -1; wm_invalidate(grow(menu_rect())); wm_invalidate(taskbar()); }
static void menu_pick(int i) {
    menu_toggle(0);
    if (i < APP_COUNT) apps[i].open(); else shutdown(i == APP_COUNT);
}
static window *win_at(int x, int y) {
    if (y >= scr_h - TASK_H) return NULL;
    for (int i = nwin - 1; i >= 0; i--) if (!wins[i]->minimized) {
        rect r = wins[i]->r; int m = wins[i]->fixed || wins[i]->maximized ? 0 : 5;
        if (inside((rect){ r.x - m, r.y - m, r.w + 2 * m, r.h + 2 * m }, x, y)) return wins[i];
    }
    return NULL;
}
static int edges_at(window *w, int x, int y) {         /* 1 left, 2 right, 4 top, 8 bottom */
    if (!w || w->fixed || w->maximized) return 0;
    rect r = w->r; int e = 0, c = 14;
    int l = x < r.x + 3, ri = x >= r.x + r.w - 3, t = y < r.y + 3, b = y >= r.y + r.h - 3;
    if (!(l | ri | t | b)) return 0;
    if (x < r.x + (t | b ? c : 3)) e |= 1; else if (x >= r.x + r.w - (t | b ? c : 3)) e |= 2;
    if (y < r.y + (l | ri ? c : 3)) e |= 4; else if (y >= r.y + r.h - (l | ri ? c : 3)) e |= 8;
    return e;
}
static void to_content(window *w, int type, int dz) { rect c = win_content(w); if (w->mouse) w->mouse(w, type, mx - c.x, my - c.y, dz); }

static void hover(void) {
    int hb = -1, ht = -1, hi = -1, ms = -1; static int start_was; window *w = NULL;
    int in_menu = menu_open && over(menu_rect());
    if (in_menu) { for (int i = 0; i < MENU_ROWS; i++) if (over(menu_row(i))) ms = i; if (ms < 0) ms = menu_sel; }
    else if (over(taskbar())) { for (int i = 0; i < nwin; i++) if (over(task_btn(i))) ht = i; ms = menu_sel; }
    else {
        ms = menu_sel;
        if ((w = win_at(mx, my))) { for (int i = 0; i < 3; i++) if (over(win_button(w, i))) hb = i; }
        else for (int i = 0; i < APP_COUNT; i++) if (over(desk_icon(i))) hi = i;
    }
    if (ms != menu_sel) { menu_sel = ms; wm_invalidate(menu_rect()); }
    int st = over(start_btn());
    if (ht != hover_task || st != start_was) { hover_task = ht; start_was = st; wm_invalidate(taskbar()); }
    if (hi != hover_icon) { if (hover_icon >= 0) wm_invalidate(desk_icon(hover_icon)); if (hi >= 0) wm_invalidate(desk_icon(hi)); hover_icon = hi; }
    if (w != hover_win || hb != hover_btn) {
        if (hover_win && w != hover_win) { window *o = hover_win; if (o->mouse) o->mouse(o, M_LEAVE, -1, -1, 0); }
        for (int k = 0; k < 2; k++) { window *z = k ? w : hover_win; if (z) wm_invalidate((rect){ z->r.x + z->r.w - 110, z->r.y, 110, TITLE_H }); }
        hover_win = w; hover_btn = hb;
    }
    int e = grab == G_SIZE ? edges : in_menu || grab || hb >= 0 ? 0 : edges_at(w, mx, my);
    const icon *was = cursor;
    cursor = !e ? &cur_arrow : e == 1 || e == 2 ? &cur_ew : e == 4 || e == 8 ? &cur_ns : e == 5 || e == 10 ? &cur_nwse : &cur_nesw;
    if (cursor != was) wm_invalidate((rect){ mx - 13, my - 13, 40, 40 });
}
static void press(void) {
    static u32 last; static int lx, ly; u32 now = now_ms();
    int dbl = last && now - last < 450 && ABS_NEAR(mx, lx) && ABS_NEAR(my, ly);
    last = dbl ? 0 : now; lx = mx; ly = my;
    if (menu_open) {
        if (over(menu_rect())) { for (int i = 0; i < MENU_ROWS; i++) if (over(menu_row(i))) { menu_pick(i); return; } return; }
        menu_toggle(0);
        if (over(start_btn())) return;
    }
    if (over(taskbar())) {
        if (over(start_btn())) { menu_toggle(1); return; }
        for (int i = 0; i < nwin; i++) if (over(task_btn(i))) { if (win_focused(order[i])) minimize(order[i]); else raise(order[i]); return; }
        return;
    }
    window *w = win_at(mx, my);
    if (sel_icon >= 0) { wm_invalidate(desk_icon(sel_icon)); sel_icon = -1; }
    if (!w) {
        for (int i = 0; i < APP_COUNT; i++) if (over(desk_icon(i))) {
            if (dbl) apps[i].open(); else { sel_icon = i; wm_invalidate(desk_icon(i)); }
        }
        return;
    }
    if (!win_focused(w)) raise(w);
    for (int i = 0; i < 3; i++) if (over(win_button(w, i))) {
        if (i == 0) win_close(w); else if (i == 1) toggle_max(w); else minimize(w);
        return;
    }
    gwin = w; gx = mx; gy = my; gr = w->r;
    if ((edges = edges_at(w, mx, my))) grab = G_SIZE;
    else if (my < w->r.y + TITLE_H) { if (dbl) { toggle_max(w); gwin = NULL; } else grab = w->maximized ? G_NONE : G_MOVE; }
    else { grab = G_CONTENT; to_content(w, M_DOWN, 0); }
}
static void drag(void) {
    int dx = mx - gx, dy = my - gy; rect r = gr;
    if (grab == G_MOVE) { r.x += dx; r.y = CLAMP(r.y + dy, 0, scr_h - TASK_H - 20); inval_win(gwin); gwin->r = r; inval_win(gwin); }
    else if (grab == G_SIZE) {
        if (edges & 1) { int w = MAX(gwin->min_w, r.w - dx); r.x += r.w - w; r.w = w; }
        if (edges & 2) r.w = MAX(gwin->min_w, r.w + dx);
        if (edges & 4) { int h = CLAMP(r.h - dy, gwin->min_h, r.y + r.h); r.y += r.h - h; r.h = h; }
        if (edges & 8) r.h = MAX(gwin->min_h, r.h + dy);
        set_rect(gwin, r);
    } else if (grab == G_CONTENT) to_content(gwin, M_MOVE, 0);
}
static void on_mouse(event *e) {
    if (e->dx || e->dy) {
        wm_invalidate((rect){ mx - 13, my - 13, 40, 40 });
        mx = CLAMP(mx + e->dx, 0, scr_w - 1); my = CLAMP(my + e->dy, 0, scr_h - 1);
        if (grab) drag(); else if (hover_win && win_at(mx, my) == hover_win && !menu_open) to_content(hover_win, M_MOVE, 0);
    }
    int was = buttons; buttons = e->buttons;
    if ((buttons & 1) && !(was & 1)) press();
    if (!(buttons & 1) && (was & 1)) { if (grab == G_CONTENT) to_content(gwin, M_UP, 0); grab = G_NONE; gwin = NULL; }
    if (e->dz) { window *w = win_at(mx, my); if (w && !menu_open) to_content(w, M_WHEEL, e->dz); }
    hover();
    wm_invalidate((rect){ mx - 13, my - 13, 40, 40 });
}
static void on_key(event *e) {
    if (e->key == K_SUPER || (e->key == ' ' && (e->mods & MOD_CTRL))) { menu_toggle(!menu_open); return; }
    if (menu_open) {
        int n = MENU_ROWS;
        if (e->key == K_ESC) menu_toggle(0);
        else if (e->key == K_DOWN || e->key == '\t') { menu_sel = (menu_sel + 1) % n; wm_invalidate(menu_rect()); }
        else if (e->key == K_UP) { menu_sel = (MAX(menu_sel, 0) + n - 1) % n; wm_invalidate(menu_rect()); }
        else if (e->key == '\n' && menu_sel >= 0) menu_pick(menu_sel);
        return;
    }
    if (e->key == '\t' && (e->mods & (MOD_ALT | MOD_CTRL))) { if (nwin) raise(wins[0]); return; }      /* cycle windows */
    if (e->key == K_F4) { if ((e->mods & MOD_ALT) && top_win()) win_close(top_win()); return; }
    if (top_win() && top_win()->key) top_win()->key(top_win(), e);
}

void wm_run(void *arg) {
    (void)arg;
    wall = kmalloc(scr_w * scr_h * 4);
    clock_now = rtc_read();
    wm_set_wallpaper(0);
    mx = scr_w / 2; my = scr_h / 2;
    terminal_open();
    klog("desktop: ready after %d ms", now_ms());
    u32 last_tick = 0, last_sec = 0;
    for (;;) {
        event e;
        while (event_pop(&e)) if (!farewell) { if (e.type == EV_KEY) on_key(&e); else on_mouse(&e); }
        for (int i = 0; i < APP_COUNT; i++) if (open_req[i]) { open_req[i] = 0; apps[i].open(); }
        u32 now = now_ms();
        if (now - last_tick >= 16) {
            last_tick = now;
            window *snap[MAX_WIN]; int n = nwin; memcpy(snap, wins, sizeof snap);     /* a tick may close its window */
            for (int i = 0; i < n; i++) if (snap[i]->tick) snap[i]->tick(snap[i]);
        }
        if (now - last_sec >= 1000) {
            last_sec = now; int m = clock_now.min; clock_now = rtc_read();
            if (m != clock_now.min) wm_invalidate((rect){ scr_w - 110, scr_h - TASK_H, 110, TASK_H });
        }
        if (ndirty) hover();                           /* windows may have moved under the pointer */
        for (int i = 0; i < ndirty; i++) compose(dirty[i]);
        ndirty = 0;
        thread_sleep(8);
    }
}
