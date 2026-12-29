/* Timer, PS/2 keyboard and mouse, clock, serial port, PCI and power. */
#include "common.h"

volatile u32 ticks;
int event_thread;
static event queue[256];
static volatile u32 qhead, qtail;

static void push(event e) {                            /* called with interrupts off */
    if (qhead - qtail < COUNT(queue)) queue[qhead++ % COUNT(queue)] = e;
    thread_wake(event_thread);
}
int event_pop(event *e) {
    u32 f = irq_save(); int ok = qhead != qtail;
    if (ok) *e = queue[qtail++ % COUNT(queue)];
    irq_restore(f); return ok;
}
static void timer_irq(void) { ticks++; }

/* ---- keyboard: scancode set 1, US layout ---- */
static const char lower[] = "\0\033" "1234567890-=\b\tqwertyuiop[]\n\0asdfghjkl;'`\0\\zxcvbnm,./\0*\0 ";
static const char upper[] = "\0\033" "!@#$%^&*()_+\b\tQWERTYUIOP{}\n\0ASDFGHJKL:\"~\0|ZXCVBNM<>?\0*\0 ";
static int mods, caps, ext;

static void key_irq(void) {
    if ((inb(0x64) & 0x21) != 1) return;
    u8 sc = inb(0x60);
    if (sc == 0xe0) { ext = 1; return; }
    if (sc >= 0xe1) return;
    int up = sc & 0x80, e = ext, key = 0, mod = 0; ext = 0; sc &= 0x7f;
    if (sc == 0x1d) mod = MOD_CTRL;
    else if (sc == 0x38) mod = MOD_ALT;
    else if ((sc == 0x2a || sc == 0x36)) { if (e) return; mod = MOD_SHIFT; }
    if (mod) { if (up) mods &= ~mod; else mods |= mod; return; }
    if (up) return;
    if (e) switch (sc) {
        case 0x48: key = K_UP; break;     case 0x50: key = K_DOWN; break;
        case 0x4b: key = K_LEFT; break;   case 0x4d: key = K_RIGHT; break;
        case 0x47: key = K_HOME; break;   case 0x4f: key = K_END; break;
        case 0x49: key = K_PGUP; break;   case 0x51: key = K_PGDN; break;
        case 0x53: key = K_DEL; break;    case 0x5b: case 0x5c: key = K_SUPER; break;
        case 0x1c: key = '\n'; break;     case 0x35: key = '/'; break;
    }
    else if (sc == 0x3a) { caps ^= 1; return; }
    else if (sc == 0x3e) key = K_F4;
    else if (sc >= 0x47 && sc <= 0x53) key = "789-456+1230."[sc - 0x47];   /* number pad */
    else if (sc < sizeof lower) {
        key = (u8)((mods & MOD_SHIFT) ? upper : lower)[sc];
        int al = (key | 32) >= 'a' && (key | 32) <= 'z';
        if (caps && al) key ^= 32;
        if ((mods & MOD_CTRL) && al) key &= 31;
    }
    if (key) push((event){ .type = EV_KEY, .key = key, .mods = mods });
}

/* ---- mouse ---- */
static int wheel, mphase; static u8 pkt[4];
static void ps2_wait(int bit) { for (int i = 0; i < 100000; i++) { int s = inb(0x64); if (bit == 1 ? s & 1 : !(s & 2)) return; } }
static void ps2_cmd(u8 c) { ps2_wait(2); outb(0x64, c); }
static void ps2_data(u8 v) { ps2_wait(2); outb(0x60, v); }
static u8   ps2_read(void) { ps2_wait(1); return inb(0x60); }
static u8   mouse_cmd(u8 v) { ps2_cmd(0xd4); ps2_data(v); return ps2_read(); }

static void mouse_irq(void) {
    if ((inb(0x64) & 0x21) != 0x21) return;
    u8 b = inb(0x60);
    if (mphase == 0 && !(b & 8)) return;               /* out of sync: wait for a header byte */
    pkt[mphase++] = b;
    if (mphase < (wheel ? 4 : 3)) return;
    mphase = 0;
    if (pkt[0] & 0xc0) return;                         /* overflow */
    int z = wheel ? (s8)(pkt[3] << 4) >> 4 : 0;
    push((event){ .type = EV_MOUSE, .buttons = pkt[0] & 7, .dz = z,
        .dx = pkt[1] - ((pkt[0] << 4) & 0x100), .dy = ((pkt[0] << 3) & 0x100) - pkt[2] });
}
static void ps2_init(void) {
    ps2_cmd(0xad); ps2_cmd(0xa7);
    while (inb(0x64) & 1) inb(0x60);
    ps2_cmd(0x20); u8 cfg = ps2_read();
    cfg = (cfg | 0x43) & ~0x30;                        /* both interrupts on, both clocks on, set 1 */
    ps2_cmd(0x60); ps2_data(cfg);
    ps2_cmd(0xae); ps2_cmd(0xa8);
    mouse_cmd(0xf6);
    const u8 knock[] = { 200, 100, 80 };               /* standard sequence that unlocks the wheel */
    for (int i = 0; i < 3; i++) { mouse_cmd(0xf3); mouse_cmd(knock[i]); }
    mouse_cmd(0xf2); wheel = ps2_read() == 3;
    mouse_cmd(0xf3); mouse_cmd(100);
    mouse_cmd(0xf4);
    klog("ps2: mouse ready, wheel=%d", wheel);
}

/* ---- real-time clock ---- */
static u8 cmos(u8 r) { outb(0x70, r); return inb(0x71); }
datetime rtc_read(void) {
    u32 f = irq_save();
    static const u8 regs[] = { 0, 2, 4, 7, 8, 9 }; int a[6], b[6];
    for (int tries = 0; tries < 5; tries++) {          /* read twice until both agree */
        for (int i = 0; i < 100000 && (cmos(10) & 0x80); i++);
        for (int i = 0; i < 6; i++) a[i] = cmos(regs[i]);
        for (int i = 0; i < 6; i++) b[i] = cmos(regs[i]);
        if (!memcmp(a, b, sizeof a)) break;
    }
    u8 st = cmos(11);
    irq_restore(f);
    int pm = a[2] & 0x80; a[2] &= 0x7f;
    if (!(st & 4)) for (int i = 0; i < 6; i++) a[i] = (a[i] >> 4) * 10 + (a[i] & 15);
    if (!(st & 2)) a[2] = a[2] % 12 + (pm ? 12 : 0);
    datetime d = { a[0], a[1], a[2], a[3], CLAMP(a[4], 1, 12), 2000 + a[5], 0 };
    static const u8 k[] = { 0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4 };
    int y = d.year - (d.mon < 3);
    d.wday = (y + y / 4 - y / 100 + y / 400 + k[d.mon - 1] + d.day) % 7;      /* 0 = Sunday */
    return d;
}

/* ---- serial, PCI, power ---- */
void serial_putc(char c) {
    if (c == '\n') serial_putc('\r');
    for (int i = 0; i < 100000 && !(inb(0x3fd) & 0x20); i++);
    outb(0x3f8, c);
}
u32 pci_read(int bus, int dev, int fn, int reg) {
    u32 f = irq_save();
    outl(0xcf8, 0x80000000u | (u32)bus << 16 | dev << 11 | fn << 8 | (reg & 0xfc));
    u32 v = inl(0xcfc); irq_restore(f); return v;
}
void reboot(void) {
    __asm__ volatile("cli");
    ps2_wait(2); outb(0x64, 0xfe);                     /* keyboard controller resets the CPU */
    for (volatile int i = 0; i < 10000000; i++);
    struct { u16 l; u32 b; } __attribute__((packed)) z = { 0, 0 };
    __asm__ volatile("lidt %0; int3" :: "m"(z));       /* otherwise force a triple fault */
    for (;;);
}
void poweroff(void) { outw(0x604, 0x2000); outw(0xb004, 0x2000); outw(0x4004, 0x3400); }   /* QEMU, older QEMU, VirtualBox */

void drivers_init(void) {
    outb(0x3f9, 0); outb(0x3fb, 0x80); outb(0x3f8, 1); outb(0x3f9, 0); outb(0x3fb, 3); outb(0x3fa, 0xc7);   /* 115200 8N1 */
    u32 div = 1193182 / HZ;
    outb(0x43, 0x36); outb(0x40, div & 0xff); outb(0x40, div >> 8);
    ps2_init();
    irq_install(0, timer_irq); irq_install(1, key_irq); irq_install(12, mouse_irq);
}
