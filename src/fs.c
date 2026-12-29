/* A small in-memory file system: a tree of nodes. Contents vanish at power off. */
#include "fs.h"
node *fs_root;

static node *lookup(node *d, const char *name, u32 n) {
    if (n == 1 && name[0] == '.') return d;
    if (n == 2 && name[0] == '.' && name[1] == '.') return d->parent;
    for (node *c = d->child; c; c = c->next) if (!strncmp(c->name, name, n) && !c->name[n]) return c;
    return NULL;
}
/* Walks all but the last component; returns the directory and the leaf name. */
static node *walk(node *at, const char *p, const char **leaf, u32 *len) {
    if (*p == '/') at = fs_root;
    for (;;) {
        while (*p == '/') p++;
        u32 n = 0; while (p[n] && p[n] != '/') n++;
        const char *q = p + n; while (*q == '/') q++;
        if (!*q) { *leaf = p; *len = n; return at; }
        if (n > 31 || !(at = lookup(at, p, n)) || !at->dir) return NULL;
        p = q;
    }
}
node *fs_find(node *cwd, const char *path) {
    const char *l; u32 n; node *d = walk(cwd, path, &l, &n);
    return !d ? NULL : !n ? d : n > 31 ? NULL : lookup(d, l, n);
}
node *fs_create(node *cwd, const char *path, int dir, const char **err) {
    const char *l; u32 n; node *d = walk(cwd, path, &l, &n);
    if (!d) { *err = "no such directory"; return NULL; }
    if (!n) { *err = "missing name"; return NULL; }
    if (n > 31) { *err = "name is too long (31 characters at most)"; return NULL; }
    if (lookup(d, l, n)) { *err = "already exists"; return NULL; }
    node *x = kmalloc_try(sizeof *x);
    if (!x) { *err = "out of memory"; return NULL; }
    strlcpy(x->name, l, n + 1); x->dir = dir; x->parent = d;
    node **at = &d->child;                             /* keep siblings sorted by name */
    while (*at && strcmp((*at)->name, x->name) < 0) at = &(*at)->next;
    x->next = *at; *at = x;
    return x;
}
int fs_write(node *f, const char *s, u32 n, int append) {
    u32 at = append ? f->size : 0;
    if (at + n > f->cap) {
        u32 cap = MAX(64u, (at + n) * 2); char *d = kmalloc_try(cap);
        if (!d) return -1;
        memcpy(d, f->data, at); kfree(f->data); f->data = d; f->cap = cap;
    }
    memmove(f->data + at, s, n); f->size = at + n;
    return 0;
}
void fs_remove(node *n) {
    while (n->child) fs_remove(n->child);
    node **at = &n->parent->child;
    while (*at != n) at = &(*at)->next;
    *at = n->next; kfree(n->data); kfree(n);
}
void fs_path(node *n, char *out, u32 cap) {
    char tmp[256]; u32 i = sizeof tmp - 1; tmp[i] = 0;
    if (n == fs_root) { strlcpy(out, "/", cap); return; }
    for (; n != fs_root; n = n->parent) {
        u32 l = strlen(n->name);
        if (l + 1 > i) break;
        i -= l; memcpy(tmp + i, n->name, l); tmp[--i] = '/';
    }
    strlcpy(out, tmp + i, cap);
}
int fs_contains(node *dir, node *n) {
    for (;; n = n->parent) { if (n == dir) return 1; if (n == fs_root) return 0; }
}
static void seed(const char *path, const char *text) { const char *e; node *f = fs_create(fs_root, path, 0, &e); if (f) fs_write(f, text, strlen(text), 0); }
void fs_init(void) {
    const char *e;
    fs_root = kmalloc(sizeof *fs_root); fs_root->dir = 1; fs_root->parent = fs_root;
    fs_create(fs_root, "home", 1, &e); fs_create(fs_root, "etc", 1, &e); fs_create(fs_root, "tmp", 1, &e);
    seed("etc/version", OS_NAME " " OS_VERSION "\n");
    seed("home/welcome.txt", "Welcome to " OS_NAME ".\n\nType 'help' to list the commands.\n"
         "Files live in memory, so they are gone after a restart.\n");
}
