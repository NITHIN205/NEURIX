/* GDT, IDT, interrupt controller, paging and the crash screen. */
#include "gfx.h"

extern u32 stub_table[49];
extern void gdt_load(void *gdtr);
static u64 gdt[3] = { 0, 0x00cf9a000000ffffull, 0x00cf92000000ffffull };   /* null, code, data */
static struct { u16 lo, sel; u8 zero, type; u16 hi; } __attribute__((packed)) idt[49];
static u32 page_dir[1024] __attribute__((aligned(4096))), page_tab[1024] __attribute__((aligned(4096)));
static irq_fn handlers[16];
struct dtr { u16 limit; u32 base; } __attribute__((packed));

/* Identity-map all 4 GB with 4 MB pages. The first 4 MB uses small pages so
 * that page 0 can stay unmapped: a NULL dereference faults instead of
 * silently corrupting memory. */
static void paging_init(void) {
    for (u32 i = 0; i < 1024; i++) { page_dir[i] = (i << 22) | 0x83; page_tab[i] = (i << 12) | 3; }
    page_tab[0] = 0;
    page_dir[0] = (u32)page_tab | 3;
    __asm__ volatile("mov %%cr4,%%eax; or $0x10,%%eax; mov %%eax,%%cr4; mov %0,%%cr3;"
                     "mov %%cr0,%%eax; or $0x80010000,%%eax; mov %%eax,%%cr0" :: "r"(page_dir) : "eax", "memory");
}
void cpu_init(void) {
    struct dtr g = { sizeof gdt - 1, (u32)gdt }, d = { sizeof idt - 1, (u32)idt };
    gdt_load(&g);
    for (int i = 0; i < 49; i++) {
        idt[i].lo = stub_table[i] & 0xffff; idt[i].hi = stub_table[i] >> 16;
        idt[i].sel = 8; idt[i].type = 0x8e;
    }
    __asm__ volatile("lidt %0" :: "m"(d));
    /* Move the PIC's 16 lines to vectors 32-47, clear of CPU exceptions. */
    outb(0x20, 0x11); outb(0xa0, 0x11); outb(0x21, 32); outb(0xa1, 40);
    outb(0x21, 4); outb(0xa1, 2); outb(0x21, 1); outb(0xa1, 1);
    outb(0x21, 0xfb); outb(0xa1, 0xff);                /* everything masked but the cascade */
    paging_init();
}
void irq_install(int irq, irq_fn fn) {
    handlers[irq] = fn;
    u16 port = irq < 8 ? 0x21 : 0xa1;
    outb(port, inb(port) & ~(1 << (irq & 7)));
}
u32 interrupt(u32 esp) {
    frame *f = (frame *)esp;
    if (f->vec == 48) return schedule(esp);            /* a thread gave up the CPU */
    if (f->vec < 32) panic("CPU exception", f);
    int irq = f->vec - 32;
    if (irq == 7 || irq == 15) {                       /* ignore spurious interrupts */
        u16 p = irq == 7 ? 0x20 : 0xa0;
        outb(p, 0x0b);
        if (!(inb(p) & 0x80)) { if (irq == 15) outb(0x20, 0x20); return esp; }
    }
    if (irq >= 8) outb(0xa0, 0x20);
    outb(0x20, 0x20);
    if (handlers[irq]) handlers[irq]();
    return irq == 0 ? schedule(esp) : esp;
}

static const char *exc[] = { "Divide error", "Debug", "NMI", "Breakpoint", "Overflow", "Bound range exceeded",
    "Invalid opcode", "No FPU", "Double fault", "", "Invalid TSS", "Segment not present", "Stack fault",
    "General protection fault", "Page fault" };

void panic(const char *msg, frame *f) {
    __asm__ volatile("cli");
    char l[128]; u32 cr2; __asm__ volatile("mov %%cr2,%0" : "=r"(cr2));
    const char *name = f && f->vec < (u32)COUNT(exc) ? exc[f->vec] : msg;
    klog("PANIC: %s vec=%d err=%x eip=%x cr2=%x thread=%d", msg, f ? (int)f->vec : -1, f ? f->err : 0, f ? f->eip : 0, cr2, thread_self());
    if (backbuf) {
        rect all = { 0, 0, scr_w, scr_h };
        gfx_clip(all); gfx_fill(0, 0, scr_w, scr_h, 0x7a2e2a);
        int x = scr_w / 8, y = scr_h / 5; u32 c = 0xfbf4e8, m = 0xe9bdb0;
        gfx_text(&font_title, x, y, OS_NAME " has stopped", c); y += 44;
        gfx_text(&font_ui, x, y, "The kernel hit an error it cannot recover from. Press any key to restart.", c); y += 44;
        gfx_text(&font_mono, x, y, name, c); y += 30;
        if (f) {
            if (f->vec == 14) { ksnprintf(l, sizeof l, "Tried to %s address %08x", f->err & 2 ? "write" : "read", cr2); gfx_text(&font_mono, x, y, l, m); y += 30; }
            #define ROW(...) ksnprintf(l, sizeof l, __VA_ARGS__); gfx_text(&font_mono, x, y, l, m); y += 22
            ROW("EIP %08x   EFLAGS %08x   ERR %08x   THREAD %d", f->eip, f->eflags, f->err, thread_self());
            ROW("EAX %08x   EBX %08x   ECX %08x   EDX %08x", f->eax, f->ebx, f->ecx, f->edx);
            ROW("ESI %08x   EDI %08x   EBP %08x   ESP %08x", f->esi, f->edi, f->ebp, f->esp_);
        }
        gfx_flush(all);
    }
    while (inb(0x64) & 1) inb(0x60);
    for (;;) if ((inb(0x64) & 0x21) == 1 && !(inb(0x60) & 0x80)) reboot();
}

static void cpuid(u32 leaf, u32 *r) { __asm__ volatile("cpuid" : "=a"(r[0]), "=b"(r[1]), "=c"(r[2]), "=d"(r[3]) : "a"(leaf), "c"(0)); }
void cpu_brand(char *out, u32 cap) {
    u32 r[13] = { 0 }; char *s = (char *)r;
    cpuid(0x80000000, r);
    if (r[0] >= 0x80000004) for (int i = 0; i < 3; i++) cpuid(0x80000002 + i, r + i * 4);
    else { u32 v[4]; cpuid(0, v); r[0] = v[1]; r[1] = v[3]; r[2] = v[2]; r[3] = 0; }
    r[12] = 0;
    while (*s == ' ') s++;
    strlcpy(out, s, cap);
}
