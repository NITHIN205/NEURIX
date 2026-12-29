/* The command shell. Each terminal runs one of these in its own thread. */
#include "terminal.h"
#include "fs.h"
#define LINE 256
#define HIST 24
typedef struct { terminal *t; node *cwd; char hist[HIST][LINE]; int nhist; } shell;
typedef struct { const char *name, *args, *help; void (*run)(shell *s, int c, char **v); } command;
extern const command commands[]; extern const int ncommands;
#define say(...) term_printf(s->t, __VA_ARGS__)
#define fail(...) do { say("\x1b[31m"); say(__VA_ARGS__); say("\x1b[0m\n"); return; } while (0)
#define FS_BEGIN sched_lock()
#define FS_END sched_unlock()

/* A deleted directory must not stay somebody's current directory. */
static shell *shells[MAX_THREADS];
static int slot(void) { for (int i = 0; i < MAX_THREADS; i++) if (threads[i].id == thread_self() && threads[i].state == T_READY) return i; return 0; }
static void leave(node *gone) {
    for (int i = 0; i < MAX_THREADS; i++)
        if (shells[i] && thread_alive(shells[i]->t->thread) && threads[i].id == shells[i]->t->thread && fs_contains(gone, shells[i]->cwd)) shells[i]->cwd = gone->parent;
}

/* ---- files ---- */
static void c_ls(shell *s, int c, char **v) {
    FS_BEGIN; node *d = c > 1 ? fs_find(s->cwd, v[1]) : s->cwd;
    if (!d) say("\x1b[31mls: %s: not found\x1b[0m\n", v[1]);
    else if (!d->dir) say("%8d  %s\n", d->size, d->name);
    else for (node *n = d->child; n; n = n->next) { if (n->dir) say("       -  \x1b[34m%s/\x1b[0m\n", n->name); else say("%8d  %s\n", n->size, n->name); }
    FS_END;
}
static void tree(shell *s, node *d, int depth) {
    for (node *n = d->child; n; n = n->next) {
        for (int i = 0; i < MIN(depth, 24); i++) say("\x1b[30m|  \x1b[0m");
        say(n->dir ? "\x1b[34m%s/\x1b[0m\n" : "%s\n", n->name);
        if (n->dir && depth < 24) tree(s, n, depth + 1);
    }
}
static void c_tree(shell *s, int c, char **v) {
    FS_BEGIN; node *d = c > 1 ? fs_find(s->cwd, v[1]) : s->cwd;
    if (d && d->dir) tree(s, d, 0); else say("\x1b[31mtree: not a directory\x1b[0m\n");
    FS_END;
}
static void c_cd(shell *s, int c, char **v) {
    FS_BEGIN; node *d = fs_find(s->cwd, c > 1 ? v[1] : "/home"); if (d && d->dir) s->cwd = d; else say("\x1b[31mcd: %s: no such directory\x1b[0m\n", c > 1 ? v[1] : "/home"); FS_END;
}
static void c_pwd(shell *s, int c, char **v) { (void)c; (void)v; char p[256]; FS_BEGIN; fs_path(s->cwd, p, sizeof p); FS_END; say("%s\n", p); }
static void make(shell *s, int c, char **v, int dir) {
    if (c < 2) fail("usage: %s <name>", v[0]);
    for (int i = 1; i < c; i++) {
        const char *e = NULL; FS_BEGIN;
        node *x = fs_find(s->cwd, v[i]);
        if ((!x || dir) && !fs_create(s->cwd, v[i], dir, &e)) say("\x1b[31m%s: %s: %s\x1b[0m\n", v[0], v[i], e);
        FS_END;
    }
}
static void c_mkdir(shell *s, int c, char **v) { make(s, c, v, 1); }
static void c_touch(shell *s, int c, char **v) { make(s, c, v, 0); }
static void c_cat(shell *s, int c, char **v) {
    if (c < 2) fail("usage: cat <file>");
    for (int i = 1; i < c; i++) {
        FS_BEGIN; node *n = fs_find(s->cwd, v[i]);
        if (!n || n->dir) say("\x1b[31mcat: %s: %s\x1b[0m\n", v[i], n ? "is a directory" : "not found");
        else { term_write(s->t, n->data, n->size); if (n->size && n->data[n->size - 1] != '\n') say("\n"); }
        FS_END;
    }
}
static void c_rm(shell *s, int c, char **v) {
    int rec = c > 1 && !strcmp(v[1], "-r");
    if (c < 2 + rec) fail("usage: rm [-r] <name>");
    for (int i = 1 + rec; i < c; i++) {
        FS_BEGIN; node *n = fs_find(s->cwd, v[i]); const char *e = NULL;
        if (!n) e = "not found"; else if (n == fs_root) e = "cannot remove the root directory";
        else if (n->dir && n->child && !rec) e = "directory is not empty (use rm -r)";
        if (e) say("\x1b[31mrm: %s: %s\x1b[0m\n", v[i], e); else { if (n->dir) leave(n); fs_remove(n); }
        FS_END;
    }
}
static void copy(shell *s, int c, char **v, int move) {
    if (c != 3) fail("usage: %s <from> <to>", v[0]);
    FS_BEGIN; const char *e = NULL; node *a = fs_find(s->cwd, v[1]), *b = fs_find(s->cwd, v[2]);
    if (!a) e = "source not found"; else if (a->dir) e = "directories are not supported";
    else {
        if (b && b->dir) { node *d = b; b = fs_find(d, a->name); if (!b) b = fs_create(d, a->name, 0, &e); }
        else if (!b) b = fs_create(s->cwd, v[2], 0, &e);
        if (b && b->dir) e = "target is a directory";
        else if (b && b != a) { if (fs_write(b, a->data, a->size, 0)) e = "out of memory"; else if (move) fs_remove(a); }
    }
    if (e) say("\x1b[31m%s: %s\x1b[0m\n", v[0], e);
    FS_END;
}
static void c_cp(shell *s, int c, char **v) { copy(s, c, v, 0); }
static void c_mv(shell *s, int c, char **v) { copy(s, c, v, 1); }
static void c_echo(shell *s, int c, char **v) {        /* echo text > file, or >> to append */
    char b[LINE + 2]; u32 n = 0; int out = 0;
    for (int i = 1; i < c; i++) if (!strcmp(v[i], ">") || !strcmp(v[i], ">>")) { out = i; break; }
    for (int i = 1; i < (out ? out : c); i++) n += ksnprintf(b + n, sizeof b - n, i > 1 ? " %s" : "%s", v[i]);
    b[n++] = '\n';
    if (!out) { term_write(s->t, b, n); return; }
    if (out != c - 2) fail("usage: echo <text> > <file>");
    FS_BEGIN; const char *e = NULL; node *f = fs_find(s->cwd, v[c - 1]);
    if (!f) f = fs_create(s->cwd, v[c - 1], 0, &e);
    if (f && f->dir) e = "is a directory"; else if (f && fs_write(f, b, n, v[out][1] == '>')) e = "out of memory";
    if (e) say("\x1b[31mecho: %s: %s\x1b[0m\n", v[c - 1], e);
    FS_END;
}

/* ---- system ---- */
static void c_ps(shell *s, int c, char **v) {
    (void)c; (void)v; say("\x1b[90m  ID  CPU     STATE    NAME\x1b[0m\n");
    for (int i = 0; i < MAX_THREADS; i++) { thread t = threads[i]; if (t.state == T_READY || t.state == T_SLEEP) say("%4d %3d.%d%%   %-8s %s\n", t.id, t.permille / 10, t.permille % 10, t.state == T_READY ? "running" : "waiting", t.name); }
}
static void spin(void *a) { (void)a; for (volatile u32 i = 0;; i++); }
static void c_spawn(shell *s, int c, char **v) { (void)c; (void)v; int id = thread_new("busy", spin, NULL, 0); if (id < 0) fail("spawn: no free thread slots"); say("Started thread %d. It uses all the CPU it can get; stop it with 'kill %d'.\n", id, id); }
static void c_kill(shell *s, int c, char **v) {
    if (c < 2) fail("usage: kill <id>");
    int r = thread_kill(atoi(v[1]));
    if (r) fail("kill: %s: %s", v[1], r == -1 ? "no such thread" : "system threads cannot be stopped");
}
static void c_mem(shell *s, int c, char **v) { (void)c; (void)v; say("Used %d KB of %d KB kernel heap (%d MB RAM installed)\n", heap_used >> 10, heap_total >> 10, (ram_kb + 1024) >> 10); }
static void c_uptime(shell *s, int c, char **v) { (void)c; (void)v; u32 t = now_ms() / 1000; say("up %d:%02d:%02d, CPU %d%%\n", t / 3600, t / 60 % 60, t % 60, (cpu_permille + 5) / 10); }
static void c_date(shell *s, int c, char **v) { (void)c; (void)v; datetime d = rtc_read(); say("%d-%02d-%02d %02d:%02d:%02d\n", d.year, d.mon, d.day, d.hour, d.min, d.sec); }
static void c_lspci(shell *s, int c, char **v) {
    (void)c; (void)v;
    static const char *cls[] = { "Legacy", "Storage", "Network", "Display", "Multimedia", "Memory", "Bridge", "Communication", "System", "Input", "Dock", "Processor", "Serial bus" };
    for (int b = 0; b < 256 && !s->t->intr; b++) for (int d = 0; d < 32; d++) for (int f = 0; f < 8; f++) {
        u32 id = pci_read(b, d, f, 0); if ((id & 0xffff) == 0xffff) { if (!f) break; continue; }
        u32 k = pci_read(b, d, f, 8) >> 24; say("%02x:%02x.%d  %04x:%04x  %s\n", b, d, f, id & 0xffff, id >> 16, k < COUNT(cls) ? cls[k] : "Other");
        if (!f && !(pci_read(b, d, 0, 12) & 0x800000)) break;
    }
}
static void c_info(shell *s, int c, char **v) {
    (void)c; (void)v; char b[52]; cpu_brand(b, sizeof b); u32 t = now_ms() / 1000;
    static const char *art[] = { "       .       ", "      / \\      ", "     /   \\     ", " .--'     '--. ", " '--.     .--' ", "     \\   /     ", "      \\ /      ", "       '       " };
    for (int i = 0; i < 8; i++) {
        say("\x1b[33m%s\x1b[0m  ", art[i]);
        if (i == 1) say("\x1b[93m" OS_NAME "\x1b[0m " OS_VERSION);
        if (i == 2) say("\x1b[36mCPU\x1b[0m      %s", b);
        if (i == 3) say("\x1b[36mMemory\x1b[0m   %d of %d MB used", heap_used >> 20, heap_total >> 20);
        if (i == 4) say("\x1b[36mDisplay\x1b[0m  %dx%d", scr_w, scr_h);
        if (i == 5) say("\x1b[36mUptime\x1b[0m   %d:%02d:%02d", t / 3600, t / 60 % 60, t % 60);
        if (i == 6) for (int k = 31; k < 38; k++) say("\x1b[%dm###", k);
        say("\x1b[0m\n");
    }
}
static void c_open(shell *s, int c, char **v) {
    static const char *n[] = { "terminal", "monitor", "settings", "about" };
    for (int i = 0; c > 1 && i < APP_COUNT; i++) if (!strcmp(v[1], n[i])) { wm_request_open(i); return; }
    fail("usage: open terminal | monitor | settings | about");
}

/* ---- calculator: a recursive-descent parser over 32-bit integers ---- */
static const char *cp; static const char *cerr;        /* used under sched_lock */
static int expr(int depth);
static int atom(int depth) {
    while (*cp == ' ') cp++;
    if (depth > 40) { cerr = "too deeply nested"; return 0; }
    if (*cp == '-') { cp++; return (int)-(u32)atom(depth + 1); }
    if (*cp == '(') { cp++; int v = expr(depth + 1); if (*cp == ')') cp++; else if (!cerr) cerr = "missing )"; while (*cp == ' ') cp++; return v; }
    if (*cp < '0' || *cp > '9') { if (!cerr) cerr = "expected a number"; return 0; }
    u64 v = 0; while (*cp >= '0' && *cp <= '9') { v = v * 10 + *cp++ - '0'; if (v > 0x7fffffff) { cerr = "number is too large"; return 0; } }
    while (*cp == ' ') cp++;
    return (int)v;
}
static int fit(long long v) { if (v > 0x7fffffffll || v < -0x80000000ll) { if (!cerr) cerr = "result is too large"; return 0; } return (int)v; }
static int term(int d) {
    int a = atom(d);
    while (!cerr && (*cp == '*' || *cp == '/' || *cp == '%')) {
        char o = *cp++; int b = atom(d);
        if (cerr) return 0;
        if (o == '*') a = fit((long long)a * b);
        else if (!b) { cerr = "division by zero"; return 0; }
        else if (b == -1) a = o == '/' ? fit(-(long long)a) : 0;
        else a = o == '/' ? a / b : a % b;
    }
    return a;
}
static int expr(int d) { int a = term(d); while (!cerr && (*cp == '+' || *cp == '-')) { char o = *cp++; int b = term(d); a = fit(o == '+' ? (long long)a + b : (long long)a - b); } return a; }
static void c_calc(shell *s, int c, char **v) {
    char b[LINE]; u32 n = 0; b[0] = 0;
    if (c < 2) fail("usage: calc <expression>, for example: calc (2 + 3) * 4");
    for (int i = 1; i < c; i++) n += ksnprintf(b + n, sizeof b - n, "%s ", v[i]);
    sched_lock(); cp = b; cerr = NULL; int r = expr(0); if (!cerr && *cp) cerr = "unexpected character"; const char *e = cerr; sched_unlock();
    if (e) fail("calc: %s", e);
    say("%d\n", r);
}
static void c_primes(shell *s, int c, char **v) {      /* a long-running job: Ctrl+C stops it, the desktop stays smooth */
    u32 n = c > 1 ? (u32)MAX(atoi(v[1]), 0) : 200000, found = 0, last = 0, t = now_ms();
    for (u32 i = 2; i <= n && !s->t->intr; i++) { int p = 1; for (u32 k = 2; k <= i / k; k++) if (i % k == 0) { p = 0; break; } if (p) { found++; last = i; } }
    if (!s->t->intr) say("%u primes up to %u, largest %u (%u ms)\n", found, n, last, now_ms() - t);
}
static void c_sleep(shell *s, int c, char **v) { int n = c > 1 ? atoi(v[1]) : 1; u32 t = now_ms(); while (!s->t->intr && (int)(now_ms() - t) / 1000 < n) thread_sleep(50); }
static void c_history(shell *s, int c, char **v) { (void)c; (void)v; for (int i = MAX(0, s->nhist - HIST); i < s->nhist; i++) say("%4d  %s\n", i + 1, s->hist[i % HIST]); }
static void c_clear(shell *s, int c, char **v) { (void)c; (void)v; term_clear(s->t); }
static void c_exit(shell *s, int c, char **v) { (void)s; (void)c; (void)v; thread_exit(); }
static void c_reboot(shell *s, int c, char **v) { (void)s; (void)c; (void)v; reboot(); }
static void c_shutdown(shell *s, int c, char **v) { (void)c; (void)v; poweroff(); say("This machine has no power control that " OS_NAME " knows. You can turn it off now.\n"); }
static void c_crash(shell *s, int c, char **v) { (void)s; (void)c; (void)v; volatile int *volatile p = NULL; *p = 1; }
static void c_help(shell *s, int c, char **v) {
    for (int i = 0; i < ncommands; i++) {
        const command *k = &commands[i]; char b[40];
        if (c > 1 && strcmp(v[1], k->name)) continue;
        ksnprintf(b, sizeof b, "%s %s", k->name, k->args); say("  \x1b[33m%-22s\x1b[0m%s\n", b, k->help);
    }
}
const command commands[] = {
    { "help", "[command]", "Show this list", c_help }, { "ls", "[path]", "List a directory", c_ls },
    { "tree", "[path]", "List everything below a directory", c_tree }, { "cd", "[path]", "Change directory", c_cd },
    { "pwd", "", "Print the current directory", c_pwd }, { "cat", "<file>", "Show a file", c_cat },
    { "echo", "<text> [> file]", "Print text, or save it (>> appends)", c_echo }, { "touch", "<file>", "Create an empty file", c_touch },
    { "mkdir", "<name>", "Create a directory", c_mkdir }, { "cp", "<from> <to>", "Copy a file", c_cp },
    { "mv", "<from> <to>", "Move or rename a file", c_mv }, { "rm", "[-r] <name>", "Remove a file or directory", c_rm },
    { "ps", "", "List threads", c_ps }, { "spawn", "", "Start a thread that keeps the CPU busy", c_spawn },
    { "kill", "<id>", "Stop a thread", c_kill }, { "mem", "", "Memory use", c_mem }, { "uptime", "", "Time since boot", c_uptime },
    { "date", "", "Date and time", c_date }, { "lspci", "", "List hardware on the PCI bus", c_lspci }, { "info", "", "System summary", c_info },
    { "open", "<app>", "Open an app window", c_open }, { "calc", "<expression>", "Integer calculator", c_calc },
    { "primes", "[limit]", "Count primes (Ctrl+C stops it)", c_primes }, { "sleep", "[seconds]", "Wait", c_sleep },
    { "history", "", "Commands you typed", c_history }, { "clear", "", "Clear the screen (Ctrl+L)", c_clear },
    { "crash", "", "Trigger a page fault to see the crash screen", c_crash }, { "exit", "", "Close this terminal", c_exit },
    { "reboot", "", "Restart", c_reboot }, { "shutdown", "", "Turn off", c_shutdown },
};
const int ncommands = COUNT(commands);

/* ---- line editor ---- */
static void prompt(shell *s) {
    char p[256]; FS_BEGIN; fs_path(s->cwd, p, sizeof p); FS_END;
    say("\x1b[36m" OS_HOST "\x1b[0m \x1b[34m%s\x1b[0m \x1b[33m>\x1b[0m ", p);
}
/* Extends the word before the cursor; lists the options when it is ambiguous. */
static int complete(shell *s, char *b, int n, int cur) {
    int st = cur; while (st && b[st - 1] != ' ') st--;
    char word[LINE], best[40] = ""; int hits = 0, len, isdir = 0;
    memcpy(word, b + st, cur - st); word[cur - st] = 0;
    int cmd = 1; for (int i = 0; i < st; i++) if (b[i] != ' ') cmd = 0;
    int sl = strlen(word); while (sl && word[sl - 1] != '/') sl--;
    char *leaf = cmd ? word : word + sl, dir[LINE]; strlcpy(dir, word, sl + 1); len = strlen(leaf);
    for (int pass = 0; pass < 2; pass++) {
        FS_BEGIN; node *d = cmd ? NULL : sl ? fs_find(s->cwd, dir) : s->cwd; node *k = d && d->dir ? d->child : NULL;
        for (int i = 0; cmd ? i < ncommands : k != NULL; i++) {
            const char *nm = cmd ? commands[i].name : k->name; int isd = cmd ? 0 : k->dir;
            if (!cmd) k = k->next;
            if (strncmp(nm, leaf, len)) continue;
            if (pass) { say("%s%s  ", nm, isd ? "/" : ""); continue; }
            if (!hits++) { strlcpy(best, nm, sizeof best); isdir = isd; } else { int j = 0; while (best[j] && best[j] == nm[j]) j++; best[j] = 0; }
        }
        FS_END;
        if (pass) { say("\n"); return -1; }
        if (!hits) return 0;
        if (hits > 1 && (int)strlen(best) == len) { term_move(s->t, s->t->last, 0); say("\n"); continue; }
        break;
    }
    char add[44]; ksnprintf(add, sizeof add, "%s%s", best + len, hits > 1 ? "" : isdir ? "/" : " ");
    int a = strlen(add); if (n + a >= LINE) return 0;
    memmove(b + cur + a, b + cur, n - cur + 1); memcpy(b + cur, add, a);
    return a;
}
static int readline(shell *s, char *b) {
    terminal *t = s->t; int n = 0, cur = 0, h = s->nhist; b[0] = 0;
    prompt(s); int l0 = t->cl, c0 = t->cc;
    for (;;) {
        int k = term_getkey(t), redraw = 1;
        if (k == '\n') { int p = c0 + n; term_move(t, l0 + p / t->cols, p % t->cols); if (t->cl > t->last) term_move(t, t->last, t->cols); say("\n"); return n; }
        if (k == 3) { say("\x1b[90m^C\x1b[0m\n"); b[0] = 0; return 0; }
        if (k == 12) { term_clear(t); prompt(s); l0 = t->cl; c0 = t->cc; }
        else if (k == '\t') { int a = complete(s, b, n, cur); if (a < 0) { prompt(s); l0 = t->cl; c0 = t->cc; } else { n += a; cur += a; } }
        else if (k == '\b') { if (cur) { memmove(b + cur - 1, b + cur, n - cur + 1); cur--; n--; } }
        else if (k == K_DEL) { if (cur < n) { memmove(b + cur, b + cur + 1, n - cur); n--; } }
        else if (k == K_LEFT) cur = MAX(0, cur - 1);
        else if (k == K_RIGHT) cur = MIN(n, cur + 1);
        else if (k == K_HOME || k == 1) cur = 0;
        else if (k == K_END || k == 5) cur = n;
        else if (k == 21) { memmove(b, b + cur, n - cur + 1); n -= cur; cur = 0; }
        else if (k == K_UP || k == K_DOWN) {
            int m = h + (k == K_UP ? -1 : 1);
            if (m < MAX(0, s->nhist - HIST) || m > s->nhist) continue;
            h = m; strlcpy(b, h == s->nhist ? "" : s->hist[h % HIST], LINE); n = cur = strlen(b);
        }
        else if (k >= 32 && k < 127) { if (n < LINE - 1) { memmove(b + cur + 1, b + cur, n - cur + 1); b[cur++] = k; n++; } }
        else redraw = 0;
        if (!redraw) continue;
        sched_lock();                                  /* repaint the line in one step */
        term_move(t, l0, c0); term_erase_below(t); term_write(t, b, n);
        int p = c0 + cur; int l = l0 + p / t->cols, c = p % t->cols;
        if (l > t->last) { l = t->last; c = t->cols; }
        term_move(t, l, c); wm_wake(); sched_unlock();
    }
}
static int split(char *b, char **v, int max) {         /* spaces separate words, double quotes group them */
    int c = 0; char *o = b;
    while (*b && c < max) {
        while (*b == ' ') b++;
        if (!*b) break;
        v[c++] = o; int q = 0;
        for (; *b && (q || *b != ' '); b++) { if (*b == '"') q ^= 1; else *o++ = *b; }
        int end = !*b; *o++ = 0; if (end) break; b++;
    }
    return c;
}
void shell_main(void *arg) {
    static shell pool[MAX_THREADS];                    /* one per thread slot, so nothing leaks when a terminal closes */
    int me = slot(); shell *s = &pool[me]; char b[LINE], *v[64];
    memset(s, 0, sizeof *s); s->t = arg;
    FS_BEGIN; s->cwd = fs_find(fs_root, "home"); if (!s->cwd) s->cwd = fs_root; shells[me] = s; FS_END;
    s->t->thread = thread_self();
    say("\x1b[93m" OS_NAME "\x1b[0m " OS_VERSION "   Type \x1b[33mhelp\x1b[0m to see what you can do.\n\n");
    for (;;) {
        int n = readline(s, b); s->t->intr = 0;
        if (!n) continue;
        if (!s->nhist || strcmp(s->hist[(s->nhist - 1) % HIST], b)) strlcpy(s->hist[s->nhist++ % HIST], b, LINE);
        int c = split(b, v, COUNT(v)), i = 0;
        if (!c) continue;
        while (i < ncommands && strcmp(commands[i].name, v[0])) i++;
        if (i == ncommands) say("\x1b[31m%s: command not found.\x1b[0m Type \x1b[33mhelp\x1b[0m for the list.\n", v[0]);
        else { s->t->busy = 1; commands[i].run(s, c, v); s->t->busy = 0; }
        if (s->t->intr) say("\x1b[90m^C\x1b[0m\n");
        s->t->intr = 0;
    }
}
