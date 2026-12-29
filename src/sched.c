/* Preemptive round-robin kernel threads. The timer calls schedule() 250 times
 * a second; thread 0 is the idle thread and only runs when nothing else can. */
#include "common.h"

thread threads[MAX_THREADS];
int cpu_history[120], cpu_permille;
static int cur, next_id = 1, locked, started;
static u64 slice_start;
#define CANARY 0x5afec0de

static void yield(void) { __asm__ volatile("int $48" ::: "memory"); }

u32 schedule(u32 esp) {
    if (!started) return esp;
    if (locked && threads[cur].state == T_READY) return esp;
    u64 t = rdtsc();
    threads[cur].cycles += t - slice_start; slice_start = t;
    threads[cur].esp = esp;
    if (cur && *threads[cur].stack != CANARY) panic("Kernel stack overflow", NULL);
    for (int i = 1; i < MAX_THREADS; i++)
        if (threads[i].state == T_SLEEP && threads[i].wake != FOREVER && (int)(ticks - threads[i].wake) >= 0) threads[i].state = T_READY;
    int n = 0;
    for (int i = 1; i <= MAX_THREADS; i++) {
        int k = (cur + i) % MAX_THREADS;
        if (k && threads[k].state == T_READY) { n = k; break; }
    }
    cur = n;
    return threads[n].esp;
}

static void entry(void) { threads[cur].fn(threads[cur].arg); thread_exit(); }

int thread_new(const char *name, void (*fn)(void *), void *arg, int system) {
    u32 *stack = kmalloc_try(STACK_SIZE);
    if (!stack) return -1;
    u32 f = irq_save();
    int i = 1;
    while (i < MAX_THREADS && threads[i].state != T_FREE) i++;
    if (i == MAX_THREADS) { irq_restore(f); kfree(stack); return -1; }
    thread *t = &threads[i];
    memset(t, 0, sizeof *t);
    t->id = next_id++; t->system = system; t->fn = fn; t->arg = arg; t->stack = stack;
    strlcpy(t->name, name, sizeof t->name);
    stack[0] = CANARY;
    frame *fr = (frame *)((u8 *)stack + STACK_SIZE - 16) - 1;      /* looks like an interrupted thread */
    fr->ds = fr->es = fr->fs = fr->gs = 0x10; fr->cs = 8; fr->eflags = 0x202; fr->eip = (u32)entry;
    t->esp = (u32)fr; t->state = T_READY;
    int id = t->id;
    irq_restore(f);
    return id;
}
static thread *find(int id) {
    for (int i = 0; i < MAX_THREADS; i++)
        if (threads[i].id == id && (threads[i].state == T_READY || threads[i].state == T_SLEEP)) return &threads[i];
    return NULL;
}
void thread_sleep(u32 ms) {
    u32 f = irq_save();
    threads[cur].wake = ms == FOREVER ? FOREVER : ticks + (MIN(ms, 0x7000000u) * HZ + 999) / 1000 + (ms ? 0 : 1);
    threads[cur].state = T_SLEEP;
    yield();
    irq_restore(f);
}
void thread_wake(int id) { u32 f = irq_save(); thread *t = find(id); if (t && t->state == T_SLEEP) t->state = T_READY; irq_restore(f); }
void thread_exit(void) { irq_save(); threads[cur].state = T_DEAD; yield(); for (;;); }
int thread_kill(int id) {
    u32 f = irq_save(); int r = 0; thread *t = find(id);
    if (!t) r = -1; else if (t->system) r = -2; else { t->state = T_DEAD; if (t == &threads[cur]) yield(); }
    irq_restore(f); return r;
}
int  thread_alive(int id) { u32 f = irq_save(); int r = find(id) != NULL; irq_restore(f); return r; }
int  thread_self(void) { return threads[cur].id; }
void sched_lock(void)   { u32 f = irq_save(); locked++; irq_restore(f); }
void sched_unlock(void) { u32 f = irq_save(); locked--; irq_restore(f); }

/* Once a second: work out CPU use per thread and free the stacks of dead ones. */
static void housekeeper(void *arg) {
    (void)arg;
    for (;;) {
        thread_sleep(1000);
        u32 f = irq_save(), d[MAX_THREADS], total = 0;
        for (int i = 0; i < MAX_THREADS; i++) {
            thread *t = &threads[i];
            d[i] = (u32)((t->cycles - t->seen) >> 14); t->seen = t->cycles; total += d[i];
            if (t->state == T_DEAD) { kfree(t->stack); t->state = T_FREE; }
        }
        total = MAX(total, 1u);
        for (int i = 0; i < MAX_THREADS; i++) threads[i].permille = d[i] / (total / 1000 + 1);
        cpu_permille = CLAMP(1000 - threads[0].permille, 0, 1000);
        memmove(cpu_history, cpu_history + 1, sizeof cpu_history - sizeof(int));
        cpu_history[COUNT(cpu_history) - 1] = cpu_permille;
        irq_restore(f);
    }
}
void sched_init(void) {                                /* the boot code becomes the idle thread */
    threads[0].state = T_READY; threads[0].system = 1; strlcpy(threads[0].name, "idle", 20);
    thread_new("housekeeper", housekeeper, NULL, 1);
    slice_start = rdtsc(); started = 1;
}
