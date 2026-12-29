#pragma once
#include "common.h"
typedef struct { int x, y, w, h; } rect;
typedef struct { u32 off; u8 w, h; s8 x, y; u8 adv; } glyph;
typedef struct { u8 height, ascent; const glyph *g; const u8 *px; } font;
typedef struct { int w, h; const u32 *px; } icon;

extern const font font_ui, font_bold, font_small, font_title, font_mono;
extern const icon ico_logo, ico_logo_s, ico_terminal, ico_terminal_s, ico_monitor, ico_monitor_s,
    ico_settings, ico_settings_s, ico_about, ico_about_s, cur_arrow, cur_ew, cur_ns, cur_nwse, cur_nesw,
    gl_close, gl_min, gl_max, gl_restore, gl_power, gl_restart;
int isin(int a);

extern int scr_w, scr_h;
extern u32 *backbuf;
#define R_TOP 1
#define R_BOTTOM 2
#define R_ALL 3

static inline u32 mix(u32 d, u32 s, u32 a) {          /* a: 0 keeps d, 255 gives s */
    a += a >> 7;
    u32 rb = (((s & 0xff00ff) * a + (d & 0xff00ff) * (256 - a)) >> 8) & 0xff00ff;
    u32 g  = (((s & 0x00ff00) * a + (d & 0x00ff00) * (256 - a)) >> 8) & 0x00ff00;
    return rb | g;
}
static inline int inside(rect r, int x, int y) { return x >= r.x && y >= r.y && x < r.x + r.w && y < r.y + r.h; }
rect rect_and(rect a, rect b);
rect rect_or(rect a, rect b);

void gfx_init(u32 fb, u32 pitch, int w, int h, int bpp);
void gfx_clip(rect r);
rect gfx_get_clip(void);
void gfx_flush(rect r);                                /* back buffer -> screen */
void gfx_fill(int x, int y, int w, int h, u32 color);
void gfx_fill_a(int x, int y, int w, int h, u32 color, int alpha);
void gfx_round(int x, int y, int w, int h, int r, int corners, u32 color, int alpha);
void gfx_shadow(rect r);
void gfx_image(int x, int y, const u32 *px, int w, int h);
void gfx_icon(int x, int y, const icon *i);
int  gfx_char(const font *f, int x, int y, char c, u32 color);
int  gfx_text(const font *f, int x, int y, const char *s, u32 color);   /* y is the top of the line */
int  gfx_text_w(const font *f, const char *s);
void gfx_text_fit(const font *f, int x, int y, int maxw, const char *s, u32 color);

/* wallpaper.c */
#define WALLPAPERS 3
extern const char *wallpaper_names[WALLPAPERS];
void wallpaper_render(u32 *px, int w, int h, int which);
