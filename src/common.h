#pragma once
#include "config.h"
typedef unsigned char u8;  typedef unsigned short u16; typedef unsigned int u32; typedef unsigned long long u64;
typedef signed char s8;    typedef short s16;
typedef __builtin_va_list va_list;
#define NULL ((void *)0)
#define va_start __builtin_va_start
#define va_end   __builtin_va_end
#define va_arg   __builtin_va_arg
#define MIN(a,b) ((a) < (b) ? (a) : (b))
#define MAX(a,b) ((a) > (b) ? (a) : (b))
#define CLAMP(v,lo,hi) MAX(lo, MIN(v, hi))
#define COUNT(a) ((int)(sizeof(a) / sizeof((a)[0])))

/* ---- CPU helpers ---- */
static inline void outb(u16 p, u8 v)  { __asm__ volatile("outb %0,%1" :: "a"(v), "Nd"(p)); }
static inline void outw(u16 p, u16 v) { __asm__ volatile("outw %0,%1" :: "a"(v), "Nd"(p)); }
static inline void outl(u16 p, u32 v) { __asm__ volatile("outl %0,%1" :: "a"(v), "Nd"(p)); }
static inline u8  inb(u16 p) { u8 v;  __asm__ volatile("inb %1,%0" : "=a"(v) : "Nd"(p)); return v; }
static inline u32 inl(u16 p) { u32 v; __asm__ volatile("inl %1,%0" : "=a"(v) : "Nd"(p)); return v; }
static inline u64 rdtsc(void) { u64 v; __asm__ volatile("rdtsc" : "=A"(v)); return v; }
static inline u32 irq_save(void) { u32 f; __asm__ volatile("pushfl; popl %0; cli" : "=r"(f) :: "memory"); return f; }
static inline void irq_restore(u32 f) { __asm__ volatile("pushl %0; popfl" :: "r"(f) : "memory", "cc"); }

/* ---- lib.c ---- */
void *memcpy(void *d, const void *s, u32 n);
void *memset(void *d, int c, u32 n);
void *memmove(void *d, const void *s, u32 n);
int   memcmp(const void *a, const void *b, u32 n);
u32   strlen(const char *s);
int   strcmp(const char *a, const char *b);
int   strncmp(const char *a, const char *b, u32 n);
void  strlcpy(char *d, const char *s, u32 cap);
int   atoi(const char *s);
int   kvsnprintf(char *buf, u32 cap, const char *fmt, va_list ap);
int   ksnprintf(char *buf, u32 cap, const char *fmt, ...) __attribute__((format(printf, 3, 4)));
void  klog(const char *fmt, ...) __attribute__((format(printf, 1, 2)));   /* to serial port COM1 */

/* ---- heap.c ---- */
void  heap_init(u32 start, u32 end);
void *kmalloc(u32 n);               /* zeroed; panics when memory runs out */
void *kmalloc_try(u32 n);           /* zeroed; NULL when memory runs out */
void  kfree(void *p);
extern u32 heap_used, heap_total, ram_kb;

/* ---- cpu.c ---- */
typedef struct {
    u32 gs, fs, es, ds, edi, esi, ebp, esp_, ebx, edx, ecx, eax;
    u32 vec, err, eip, cs, eflags;
} frame;
typedef void (*irq_fn)(void);
void cpu_init(void);
void irq_install(int irq, irq_fn fn);
void panic(const char *msg, frame *f) __attribute__((noreturn));
void cpu_brand(char *out, u32 cap);

/* ---- sched.c ---- */
enum { T_FREE, T_READY, T_SLEEP, T_DEAD };
#define MAX_THREADS 32
#define STACK_SIZE  32768
typedef struct {
    int id, state, system; char name[20];
    u32 esp; u32 *stack; u32 wake;
    void (*fn)(void *); void *arg;
    u64 cycles, seen; int permille;
} thread;
extern thread threads[MAX_THREADS];
extern int cpu_history[120], cpu_permille;      /* one sample per second, newest last */
void sched_init(void);
u32  schedule(u32 esp);
int  thread_new(const char *name, void (*fn)(void *), void *arg, int system);
void thread_sleep(u32 ms);          /* thread_wake() can end it early */
void thread_wake(int id);
void thread_exit(void) __attribute__((noreturn));
int  thread_kill(int id);           /* 0 ok, -1 no such thread, -2 protected */
int  thread_alive(int id);
int  thread_self(void);
void sched_lock(void);              /* no preemption while held; do not sleep */
void sched_unlock(void);
#define FOREVER 0xffffffffu

/* ---- drivers.c ---- */
#define HZ 250
extern volatile u32 ticks;
static inline u32 now_ms(void) { return ticks * (1000 / HZ); }
void drivers_init(void);
typedef struct { int sec, min, hour, day, mon, year, wday; } datetime;
datetime rtc_read(void);
void serial_putc(char c);
void reboot(void) __attribute__((noreturn));
void poweroff(void);                /* returns if the machine has no known power port */
u32  pci_read(int bus, int dev, int fn, int reg);

enum { EV_KEY, EV_MOUSE };
enum { K_UP = 256, K_DOWN, K_LEFT, K_RIGHT, K_HOME, K_END, K_PGUP, K_PGDN, K_DEL, K_SUPER, K_F4, K_ESC = 27 };
enum { MOD_SHIFT = 1, MOD_CTRL = 2, MOD_ALT = 4 };
typedef struct { int type, key, mods, dx, dy, dz, buttons; } event;
int  event_pop(event *e);
extern int event_thread;            /* thread woken when input arrives */
