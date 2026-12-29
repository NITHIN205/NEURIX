#pragma once
#include "common.h"
typedef struct node { char name[32]; int dir; struct node *parent, *child, *next; char *data; u32 size, cap; } node;
extern node *fs_root;
void  fs_init(void);
node *fs_find(node *cwd, const char *path);
node *fs_create(node *cwd, const char *path, int dir, const char **err);
int   fs_write(node *f, const char *s, u32 n, int append);     /* 0, or -1 when out of memory */
void  fs_remove(node *n);
void  fs_path(node *n, char *out, u32 cap);
int   fs_contains(node *dir, node *n);
/* Callers hold sched_lock() so that two shells never edit the tree at once. */
