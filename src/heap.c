/* Kernel heap: a first-fit list of blocks, merged with free neighbours on kfree. */
#include "common.h"

typedef struct block { u32 size, used; struct block *prev, *next; } block;   /* 16 bytes */
static block *head;
u32 heap_used, heap_total, ram_kb;

void heap_init(u32 start, u32 end) {
    start = (start + 15) & ~15u; end &= ~15u;
    head = (block *)start;
    *head = (block){ end - start - sizeof(block), 0, NULL, NULL };
    heap_total = head->size;
}
void *kmalloc_try(u32 n) {
    if (n > heap_total) return NULL;
    n = (MAX(n, 1u) + 15) & ~15u;
    u32 f = irq_save();
    block *b = head;
    while (b && (b->used || b->size < n)) b = b->next;
    if (!b) { irq_restore(f); return NULL; }
    if (b->size >= n + sizeof(block) + 16) {           /* split off the tail */
        block *t = (block *)((u8 *)(b + 1) + n);
        *t = (block){ b->size - n - sizeof(block), 0, b, b->next };
        if (t->next) t->next->prev = t;
        b->next = t; b->size = n;
    }
    b->used = 1; heap_used += b->size + sizeof(block);
    irq_restore(f);
    return memset(b + 1, 0, n);
}
void *kmalloc(u32 n) { void *p = kmalloc_try(n); if (!p) panic("Out of memory", NULL); return p; }
static void absorb_next(block *b) {
    block *n = b->next;
    b->size += n->size + sizeof(block); b->next = n->next;
    if (b->next) b->next->prev = b;
}
void kfree(void *p) {
    if (!p) return;
    u32 f = irq_save();
    block *b = (block *)p - 1;
    if (b->used != 1) panic("kfree: bad pointer", NULL);
    b->used = 0; heap_used -= b->size + sizeof(block);
    if (b->next && !b->next->used) absorb_next(b);
    if (b->prev && !b->prev->used) absorb_next(b->prev);
    irq_restore(f);
}
