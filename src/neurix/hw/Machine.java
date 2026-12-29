package neurix.hw;

/** Serial log, PCI, processor name and power control. */
public final class Machine {
    public static int ramKb;

    public static void init() {
        int[] uart = { 0x3f9, 0, 0x3fb, 0x80, 0x3f8, 1, 0x3f9, 0, 0x3fb, 3, 0x3fa, 0xc7 };       // COM1, 115200 baud
        for (int i = 0; i < uart.length; i += 2) Native.out8(uart[i], uart[i + 1]);
    }
    public static void log(String s) { for (int i = 0; i < s.length(); i++) send(s.charAt(i)); send('\r'); send('\n'); }
    private static void send(int c) { for (int i = 0; i < 100000 && (Native.in8(0x3fd) & 0x20) == 0; i++); Native.out8(0x3f8, c); }

    public static int pci(int bus, int dev, int fn, int reg) {
        int state = Native.irqSave();
        Native.out32(0xcf8, 0x80000000 | bus << 16 | dev << 11 | fn << 8 | reg & 0xfc);
        int v = Native.in32(0xcfc); Native.irqRestore(state); return v;
    }
    public static String cpuName() {
        StringBuilder b = new StringBuilder();
        int highest = Native.cpuid(0x80000000, 0);
        if (highest < 0 && highest >= 0x80000004) for (int leaf = 0x80000002; leaf <= 0x80000004; leaf++) for (int r = 0; r < 4; r++) word(b, Native.cpuid(leaf, r));
        String s = b.toString().trim();
        if (!s.isEmpty()) return s;
        b = new StringBuilder();                                        // no name given: fall back to the maker
        word(b, Native.cpuid(0, 1)); word(b, Native.cpuid(0, 3)); word(b, Native.cpuid(0, 2));
        return b.toString().trim() + " (x86)";
    }
    private static void word(StringBuilder b, int w) { for (int i = 0; i < 4; i++, w >>>= 8) if ((w & 255) >= 32) b.append((char) (w & 255)); }

    public static void reboot() {
        Native.irqSave();
        for (int i = 0; i < 100000 && (Native.in8(0x64) & 2) != 0; i++);
        Native.out8(0x64, 0xfe);                                        // the keyboard controller resets the CPU
        for (int i = 0; i < 1000000; i++) Native.in8(0x80);
        Native.loadIdt(Native.addressOf(new int[4]) + 12); Native.breakpoint();     // otherwise force a triple fault
    }
    /** Returns only if this machine's power port is not one we know. */
    public static void powerOff() { Native.out16(0x604, 0x2000); Native.out16(0xb004, 0x2000); Native.out16(0x4004, 0x3400); }
}
