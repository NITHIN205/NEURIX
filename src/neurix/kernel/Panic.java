package neurix.kernel;

import neurix.Config;
import neurix.hw.*;
import neurix.ui.*;

/** The crash screen, for errors the kernel cannot recover from. */
public final class Panic {
    private static final String[] NAMES = { "Divide error", "Debug", "NMI", "Breakpoint", "Overflow", "Bound range exceeded", "Invalid opcode", "No FPU",
        "Double fault", "", "Invalid TSS", "Segment not present", "Stack fault", "General protection fault", "Page fault" };

    public static void fault(int sp) {
        int v = Native.peek(sp + Interrupts.VECTOR * 4);
        stop(v < NAMES.length ? NAMES[v] : "CPU exception " + v, sp);
    }
    private static String reg(String name, int sp, int at) { return name + " " + Text.hex(Native.peek(sp + at * 4), 8) + "   "; }

    public static void stop(String message, int sp) {
        Native.irqSave();
        int who = Scheduler.current == null ? 0 : Scheduler.current.id;
        Machine.log("PANIC: " + message + " thread=" + who + (sp == 0 ? "" : " eip=" + Text.hex(Native.peek(sp + Interrupts.EIP * 4), 8) + " address=" + Text.hex(Native.faultAddress(), 8)));
        Graphics g = Graphics.screen;
        if (g != null) {
            g.clip(g.bounds()); g.fill(0, 0, g.width, g.height, 0x7a2e2a);
            int x = g.width / 8, y = g.height / 5, c = 0xfbf4e8, m = 0xe9bdb0;
            g.text(Font.TITLE, x, y, Config.NAME + " has stopped", c); y += 44;
            g.text(Font.UI, x, y, "The kernel hit an error it cannot recover from. Press any key to restart.", c); y += 44;
            g.text(Font.MONO, x, y, message, c); y += 30;
            if (sp != 0) {
                if (Native.peek(sp + Interrupts.VECTOR * 4) == 14) {
                    g.text(Font.MONO, x, y, "Tried to " + ((Native.peek(sp + Interrupts.ERROR * 4) & 2) != 0 ? "write" : "read") + " address " + Text.hex(Native.faultAddress(), 8), m); y += 30;
                }
                g.text(Font.MONO, x, y, reg("EIP", sp, Interrupts.EIP) + reg("FLG", sp, Interrupts.FLAGS) + reg("ERR", sp, Interrupts.ERROR) + "THREAD " + who, m); y += 22;
                g.text(Font.MONO, x, y, reg("EAX", sp, Interrupts.EAX) + reg("EBX", sp, Interrupts.EBX) + reg("ECX", sp, Interrupts.ECX) + reg("EDX", sp, Interrupts.EDX), m); y += 22;
                g.text(Font.MONO, x, y, reg("ESI", sp, Interrupts.ESI) + reg("EDI", sp, Interrupts.EDI) + reg("EBP", sp, Interrupts.EBP) + reg("ESP", sp, Interrupts.ESP), m);
            }
            g.flush(g.bounds());
        }
        Input.waitForKey();
        Machine.reboot();
    }
}
