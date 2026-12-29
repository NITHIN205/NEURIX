#pragma once
#include "gfx.h"
/* Palette shared by the desktop and every app */
#define C_BG     0x1b2130
#define C_BAR    0x232a3b
#define C_RAISE  0x2c3549
#define C_LINE   0x36405a
#define C_TEXT   0xe6e9f0
#define C_DIM    0x9aa6be
#define C_RED    0xd9694f
#define TITLE_H  34
#define TASK_H   46
#define RADIUS   10

enum { M_DOWN, M_UP, M_MOVE, M_WHEEL, M_LEAVE };
enum { APP_TERMINAL, APP_MONITOR, APP_SETTINGS, APP_ABOUT, APP_COUNT };

typedef struct window window;
struct window {
    rect r, saved;                  /* outer frame, title bar included */
    char title[48];
    int app, minimized, maximized, min_w, min_h, fixed;
    u32 bg;
    void *data;
    void (*paint)(window *w, rect c);                              /* c is the content area on screen */
    void (*key)(window *w, event *e);
    void (*mouse)(window *w, int type, int x, int y, int dz);      /* content coordinates */
    void (*tick)(window *w);                                       /* about 60 times a second */
    void (*close)(window *w);
    void (*resized)(window *w);
};
typedef struct { const char *name, *about; const icon *big, *small; void (*open)(void); } app_info;
extern const app_info apps[APP_COUNT];
extern struct settings { int wallpaper, accent, clock12; } settings;
#define ACCENTS 5
extern const u32 accents[ACCENTS];
#define ACCENT accents[settings.accent]
extern datetime clock_now;

window *win_new(int app, const char *title, int w, int h);
window *win_find(int app);          /* brings an existing window to the front, or NULL */
rect win_content(window *w);
void win_close(window *w);
void win_redraw(window *w);
int  win_focused(window *w);
void wm_invalidate(rect r);
void wm_set_wallpaper(int which);
void wm_request_open(int app);      /* safe to call from any thread */
void wm_wake(void);
void wm_run(void *arg);

void terminal_open(void); void monitor_open(void); void settings_open(void); void about_open(void);
