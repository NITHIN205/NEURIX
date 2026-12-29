package neurix.hw;

import neurix.kernel.Panic;
import neurix.kernel.Scheduler;

/** Descriptor tables, the interrupt controller, paging, and the first Java code to run on every interrupt. */
public final class Interrupts {
    public static final int YIELD = 48;
    /** Word offsets in the frame that boot.asm pushes. */
    public static final int EDI = 5, ESI = 6, EBP = 7, ESP = 8, EBX = 9, EDX = 10, ECX = 11, EAX = 12, VECTOR = 13, ERROR = 14, EIP = 15, CS = 16, FLAGS = 17, WORDS = 18;

    private static final Runnable[] handlers = new Runnable[16];
    private static final int[] gdt = { 0, 0, 0x0000ffff, 0x00cf9a00, 0x0000ffff, 0x00cf9200 };        // null, code, data
    private static final int[] idt = new int[49 * 2], pointer = new int[2], pages = new int[3 * 1024];

    /** Heap objects never move, so hardware can use the arrays directly. */
    private static int data(int[] a) { return Native.addressOf(a) + 12; }
    private static int table(int[] t) {                                 // a 16-bit limit followed by a 32-bit address
        int p = data(pointer); Native.poke16(p, t.length * 4 - 1); Native.poke(p + 2, data(t)); return p;
    }
    public static void init() {
        Native.loadGdt(table(gdt));
        for (int i = 0; i < 49; i++) {
            int stub = Native.interruptStub(i);
            idt[i * 2] = stub & 0xffff | 8 << 16; idt[i * 2 + 1] = stub & 0xffff0000 | 0x8e00;
        }
        Native.loadIdt(table(idt));
        // Move the controller's 16 lines to vectors 32-47, clear of CPU exceptions, and mask all but the cascade.
        int[] setup = { 0x20, 0x11, 0xa0, 0x11, 0x21, 32, 0xa1, 40, 0x21, 4, 0xa1, 2, 0x21, 1, 0xa1, 1, 0x21, 0xfb, 0xa1, 0xff };
        for (int i = 0; i < setup.length; i += 2) Native.out8(setup[i], setup[i + 1]);
        // Map all 4 GB to itself with 4 MB pages. The first 4 MB uses small pages so page 0 can stay unmapped.
        int dir = data(pages) + 4095 & ~4095, first = dir + 4096;
        for (int i = 0; i < 1024; i++) { Native.poke(dir + i * 4, i << 22 | 0x83); Native.poke(first + i * 4, i << 12 | 3); }
        Native.poke(first, 0); Native.poke(dir, first | 3);
        Native.enablePaging(dir);
    }
    public static void handle(int irq, Runnable r) {
        handlers[irq] = r;
        int port = irq < 8 ? 0x21 : 0xa1;
        Native.out8(port, Native.in8(port) & ~(1 << (irq & 7)));
    }
    static int dispatch(int sp) {
        try {
            int vector = Native.peek(sp + VECTOR * 4), irq = vector - 32;
            if (vector == YIELD) return Scheduler.next(sp);
            if (vector < 32) Panic.fault(sp);
            if (irq == 7 || irq == 15) {                                // ignore spurious interrupts
                int p = irq == 7 ? 0x20 : 0xa0;
                Native.out8(p, 0x0b);
                if ((Native.in8(p) & 0x80) == 0) { if (irq == 15) Native.out8(0x20, 0x20); return sp; }
            }
            if (irq >= 8) Native.out8(0xa0, 0x20);
            Native.out8(0x20, 0x20);
            if (handlers[irq] != null) handlers[irq].run();
            return irq == 0 ? Scheduler.next(sp) : sp;
        } catch (Throwable t) { Panic.stop("Exception in an interrupt handler: " + t, 0); return sp; }
    }
}
