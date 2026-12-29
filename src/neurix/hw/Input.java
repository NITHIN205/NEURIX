package neurix.hw;

import neurix.kernel.Scheduler;
import neurix.kernel.Task;

/** PS/2 keyboard and mouse. Interrupts put events in a queue that the desktop reads. */
public final class Input {
    public static final int UP = 256, DOWN = 257, LEFT = 258, RIGHT = 259, HOME = 260, END = 261, PAGE_UP = 262, PAGE_DOWN = 263, DELETE = 264, SUPER = 265, F4 = 266, ESC = 27;
    public static final int SHIFT = 1, CTRL = 2, ALT = 4;

    /** A key press (key != 0) or a mouse packet. */
    public static final class Event { public int key, mods, dx, dy, wheel, buttons; }

    private static final Event[] queue = new Event[256];
    private static int head, tail;
    public static Task listener;

    public static void init() {
        for (int i = 0; i < queue.length; i++) queue[i] = new Event();  // made up front, so interrupts never allocate
        command(0xad); command(0xa7);
        while ((Native.in8(0x64) & 1) != 0) Native.in8(0x60);
        command(0x20); int config = (read() | 0x43) & ~0x30;            // both interrupts and clocks on, scancode set 1
        command(0x60); data(config);
        command(0xae); command(0xa8);
        mouse(0xf6);
        int[] knock = { 200, 100, 80 };                                 // standard sequence that unlocks the wheel
        for (int rate : knock) { mouse(0xf3); mouse(rate); }
        mouse(0xf2); hasWheel = read() == 3;
        mouse(0xf3); mouse(100); mouse(0xf4);
        Interrupts.handle(1, Input::keyInterrupt);
        Interrupts.handle(12, Input::mouseInterrupt);
    }
    /** Copies the oldest event into e, or returns false. */
    public static boolean poll(Event e) {
        int state = Native.irqSave(); boolean any = head != tail;
        if (any) { Event q = queue[tail++ & 255]; e.key = q.key; e.mods = q.mods; e.dx = q.dx; e.dy = q.dy; e.wheel = q.wheel; e.buttons = q.buttons; }
        Native.irqRestore(state); return any;
    }
    private static void push(int key, int dx, int dy, int wheel) {
        if (head - tail < queue.length) { Event q = queue[head++ & 255]; q.key = key; q.mods = mods; q.dx = dx; q.dy = dy; q.wheel = wheel; q.buttons = packet[0] & 7; }
        if (listener != null) Scheduler.wake(listener);
    }

    // ---- keyboard, US layout; \1 marks keys with no character ----
    private static final String LOWER = "\1\0331234567890-=\b\tqwertyuiop[]\n\1asdfghjkl;'`\1\\zxcvbnm,./\1*\1 ";
    private static final String UPPER = "\1\033!@#$%^&*()_+\b\tQWERTYUIOP{}\n\1ASDFGHJKL:\"~\1|ZXCVBNM<>?\1*\1 ";
    private static final String KEYPAD = "789-456+1230.";
    private static int mods; private static boolean caps, extended;

    private static void keyInterrupt() {
        if ((Native.in8(0x64) & 0x21) != 1) return;
        int code = Native.in8(0x60);
        if (code == 0xe0) { extended = true; return; }
        if (code >= 0xe1) return;
        boolean up = (code & 0x80) != 0, ext = extended; extended = false; code &= 0x7f;
        int mod = code == 0x1d ? CTRL : code == 0x38 ? ALT : code == 0x2a || code == 0x36 ? SHIFT : 0;
        if (mod != 0) { if (mod == SHIFT && ext) return; if (up) mods &= ~mod; else mods |= mod; return; }
        if (up) return;
        if (code == 0x3a) { caps = !caps; return; }
        int key = ext ? extendedKey(code) : code == 0x3e ? F4 : code >= 0x47 && code <= 0x53 ? KEYPAD.charAt(code - 0x47) : code < LOWER.length() ? letter(code) : 0;
        if (key > 1) push(key, 0, 0, 0);
    }
    private static int letter(int code) {
        int key = ((mods & SHIFT) != 0 ? UPPER : LOWER).charAt(code);
        boolean alpha = (key | 32) >= 'a' && (key | 32) <= 'z';
        if (caps && alpha) key ^= 32;
        if ((mods & CTRL) == 0 || !alpha) return key;
        return (key & 31) == 1 ? HOME : key & 31;                       // Ctrl+A goes to the start of the line
    }
    private static int extendedKey(int code) {
        return switch (code) {
            case 0x48 -> UP; case 0x50 -> DOWN; case 0x4b -> LEFT; case 0x4d -> RIGHT; case 0x47 -> HOME; case 0x4f -> END;
            case 0x49 -> PAGE_UP; case 0x51 -> PAGE_DOWN; case 0x53 -> DELETE; case 0x5b, 0x5c -> SUPER; case 0x1c -> '\n'; case 0x35 -> '/';
            default -> 0;
        };
    }

    // ---- mouse ----
    private static boolean hasWheel; private static int phase; private static final int[] packet = new int[4];

    private static void waitFor(boolean toRead) { for (int i = 0; i < 100000; i++) { int s = Native.in8(0x64); if (toRead ? (s & 1) != 0 : (s & 2) == 0) return; } }
    private static void command(int c) { waitFor(false); Native.out8(0x64, c); }
    private static void data(int v) { waitFor(false); Native.out8(0x60, v); }
    private static int read() { waitFor(true); return Native.in8(0x60); }
    private static void mouse(int v) { command(0xd4); data(v); read(); }

    private static void mouseInterrupt() {
        if ((Native.in8(0x64) & 0x21) != 0x21) return;
        int b = Native.in8(0x60);
        if (phase == 0 && (b & 8) == 0) return;                         // out of step: wait for a header byte
        packet[phase++] = b;
        if (phase < (hasWheel ? 4 : 3)) return;
        phase = 0;
        if ((packet[0] & 0xc0) != 0) return;                            // overflow
        push(0, packet[1] - (packet[0] << 4 & 0x100), (packet[0] << 3 & 0x100) - packet[2], hasWheel ? packet[3] << 28 >> 28 : 0);
    }
    /** Used by the crash screen, when interrupts are off. */
    public static void waitForKey() {
        while ((Native.in8(0x64) & 1) != 0) Native.in8(0x60);
        while ((Native.in8(0x64) & 0x21) != 1 || (Native.in8(0x60) & 0x80) != 0);
    }
}
