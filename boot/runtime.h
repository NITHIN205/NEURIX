/* The only hand-written C in NEURIX: things Java has no way to say.
 * Port and memory access, a few CPU instructions, and the object layout macros
 * used by the code that tools/Aot.java generates. */
typedef unsigned char u8; typedef unsigned short u16; typedef unsigned int u32; typedef unsigned long long u64;
typedef signed char s8; typedef short s16; typedef long long s64;
typedef char *R;                                       /* a Java reference */

#define UNLIKELY(x) __builtin_expect(!!(x), 0)
#define KLASS(p) (*(const u32 **)(p))
#define ID(p) (KLASS(p)[0])
#define LEN(p) (*(int *)((p) + 8))
#define FIELD(t, p, off) (*(t *)((p) + (off)))
#define ELEM(t, p, i) (((t *)((p) + 12))[i])

R exc;                                                 /* the Java exception in flight, saved per thread by boot.asm */
static void THROW_NULL(void), THROW_BOUNDS(int, int), THROW_DIVIDE(void), THROW_CAST(void);
static R NEW_OBJECT(int), NEW_ARRAY(int, int), NEW_ARRAY2(int, int, int, int);
void gc_entry(int sp); void task_entry(void);
extern char kernel_end[], __start_jroots[], __stop_jroots[], assets[], stack_top[];
extern u32 stub_table[]; extern void gdt_load(int);

#define I static inline __attribute__((unused, always_inline))
#define ASM __asm__ volatile
I int  N_in8(int p) { u8 v; ASM("inb %w1,%0" : "=a"(v) : "Nd"(p)); return v; }
I void N_out8(int p, int v) { ASM("outb %b0,%w1" :: "a"(v), "Nd"(p)); }
I void N_out16(int p, int v) { ASM("outw %w0,%w1" :: "a"(v), "Nd"(p)); }
I int  N_in32(int p) { int v; ASM("inl %w1,%0" : "=a"(v) : "Nd"(p)); return v; }
I void N_out32(int p, int v) { ASM("outl %0,%w1" :: "a"(v), "Nd"(p)); }
I int  N_peek8(int a) { return *(volatile u8 *)a; }
I void N_poke8(int a, int v) { *(volatile u8 *)a = v; }
I void N_poke16(int a, int v) { *(volatile u16 *)a = v; }
I int  N_peek(int a) { return *(int *)a; }
I void N_poke(int a, int v) { *(int *)a = v; }
I int  N_irqSave(void) { int f; ASM("pushfl; popl %0; cli" : "=r"(f) :: "memory"); return f; }
I void N_irqRestore(int f) { ASM("pushl %0; popfl" :: "r"(f) : "memory", "cc"); }
I void N_waitForInterrupt(void) { ASM("sti; hlt" ::: "memory"); }
I void N_yield(void) { ASM("int $48" ::: "memory"); }
I s64  N_timestamp(void) { s64 v; ASM("rdtsc" : "=A"(v)); return v; }
I int  N_cpuid(int leaf, int reg) { int r[4]; ASM("cpuid" : "=a"(r[0]), "=b"(r[1]), "=c"(r[2]), "=d"(r[3]) : "a"(leaf), "c"(0)); return r[reg & 3]; }
I int  N_faultAddress(void) { int v; ASM("mov %%cr2,%0" : "=r"(v)); return v; }
I void N_loadGdt(int a) { gdt_load(a); }
I void N_loadIdt(int a) { ASM("lidt (%0)" :: "r"(a) : "memory"); }
I void N_breakpoint(void) { ASM("int3"); }
I void N_enablePaging(int dir) { ASM("mov %%cr4,%%eax; or $0x10,%%eax; mov %%eax,%%cr4; mov %0,%%cr3; mov %%cr0,%%eax; or $0x80010000,%%eax; mov %%eax,%%cr0" :: "r"(dir) : "eax", "memory"); }
I void N_copyWords(int to, int from, int n) { ASM("cld; rep movsl" : "+D"(to), "+S"(from), "+c"(n) :: "memory"); }
I void N_fillWords(int to, int v, int n) { ASM("cld; rep stosl" : "+D"(to), "+c"(n) : "a"(v) : "memory"); }
I void N_moveBytes(int to, int from, int n) {
    if ((u32)to <= (u32)from || (u32)to >= (u32)from + n) ASM("cld; rep movsb" : "+D"(to), "+S"(from), "+c"(n) :: "memory");
    else { to += n - 1; from += n - 1; ASM("std; rep movsb; cld" : "+D"(to), "+S"(from), "+c"(n) :: "memory"); }
}
I int  N_addressOf(R o) { return (int)o; }
I R    N_objectAt(int a) { return (R)a; }
I int  N_interruptStub(int i) { return stub_table[i]; }
I int  N_taskEntry(void) { return (int)task_entry; }
I int  N_heapStart(void) { return (int)kernel_end; }
I int  N_rootsStart(void) { return (int)__start_jroots; }
I int  N_rootsEnd(void) { return (int)__stop_jroots; }
I int  N_assets(void) { return (int)assets; }
I int  N_bootStackTop(void) { return (int)stack_top; }
/* Push every register to the stack first, so the collector can see references held in them. */
static __attribute__((noinline, unused)) void N_collectGarbage(void) { int sp; __builtin_unwind_init(); ASM("mov %%esp,%0" : "=r"(sp)); gc_entry(sp); ASM(""); }

/* gcc may emit calls to these. */
void *memcpy(void *d, const void *s, u32 n) { void *r = d; ASM("rep movsb" : "+D"(d), "+S"(s), "+c"(n) :: "memory"); return r; }
void *memset(void *d, int c, u32 n) { void *r = d; ASM("rep stosb" : "+D"(d), "+c"(n) : "a"(c) : "memory"); return r; }
static u64 divide(u64 a, u64 b, u64 *rem) {
    u64 q = 0, r = 0;
    for (int i = 63; i >= 0; i--) { r = r << 1 | (a >> i & 1); if (r >= b) { r -= b; q |= 1ull << i; } }
    *rem = r; return q;
}
s64 __divdi3(s64 a, s64 b) { u64 r, q = divide(a < 0 ? -(u64)a : a, b < 0 ? -(u64)b : b, &r); return (a < 0) != (b < 0) ? -q : q; }
s64 __moddi3(s64 a, s64 b) { u64 r; divide(a < 0 ? -(u64)a : a, b < 0 ? -(u64)b : b, &r); return a < 0 ? -r : r; }
