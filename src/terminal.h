#pragma once
#include "wm.h"
#define T_COLS 200
#define T_LINES 400                 /* scrollback */
typedef struct { char ch; u8 fg; } cell;
typedef struct terminal {
    window *win; int thread;
    cell line[T_LINES][T_COLS];     /* ring buffer indexed by absolute line number */
    int cols, rows;
    int cl, cc;                     /* cursor: absolute line and column */
    int base, last;                 /* first line shown after a clear, last line written */
    int scroll, fg, esc, escn;
    volatile int dlo, dhi;          /* dirty line range */
    volatile int intr;              /* Ctrl+C pressed */
    volatile int busy;              /* a command is running */
    int keys[128]; volatile u32 kh, kt;
    int blink, seen_cl, seen_cc, seen_top, seen_focus;
} terminal;
void term_puts(terminal *t, const char *s);          /* understands \x1b[3Nm / \x1b[9Nm / \x1b[0m */
void term_write(terminal *t, const char *s, u32 n);
void term_printf(terminal *t, const char *fmt, ...) __attribute__((format(printf, 2, 3)));
void term_clear(terminal *t);
void term_move(terminal *t, int line, int col);
void term_erase_below(terminal *t);                  /* from the cursor to the end */
int  term_getkey(terminal *t);                       /* blocks the calling thread */
void shell_main(void *terminal);
