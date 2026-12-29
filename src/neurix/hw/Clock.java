package neurix.hw;

/** The timer tick and the battery-backed clock. */
public final class Clock {
    public static final int HZ = 250;
    public static volatile int ticks;
    public record Time(int sec, int min, int hour, int day, int month, int year, int weekday) {}

    public static int millis() { return ticks * (1000 / HZ); }
    public static int seconds() { return ticks / HZ; }
    public static void init() {
        int divisor = 1193182 / HZ;
        Native.out8(0x43, 0x36); Native.out8(0x40, divisor & 255); Native.out8(0x40, divisor >> 8);
        Interrupts.handle(0, () -> ticks++);
    }
    private static int cmos(int reg) { Native.out8(0x70, reg); return Native.in8(0x71); }
    private static final int[] REGS = { 0, 2, 4, 7, 8, 9 }, MONTH_KEY = { 0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4 };

    public static Time now() {
        int[] a = new int[6]; int state = Native.irqSave();
        for (int tries = 0; tries < 5; tries++) {                       // read twice until both agree
            for (int i = 0; i < 100000 && (cmos(10) & 0x80) != 0; i++);
            boolean same = true;
            for (int i = 0; i < 6; i++) a[i] = cmos(REGS[i]);
            for (int i = 0; i < 6; i++) same &= a[i] == cmos(REGS[i]);
            if (same) break;
        }
        int mode = cmos(11);
        Native.irqRestore(state);
        boolean pm = (a[2] & 0x80) != 0; a[2] &= 0x7f;
        if ((mode & 4) == 0) for (int i = 0; i < 6; i++) a[i] = (a[i] >> 4) * 10 + (a[i] & 15);
        if ((mode & 2) == 0) a[2] = a[2] % 12 + (pm ? 12 : 0);
        int month = Math.max(1, Math.min(12, a[4])), year = 2000 + a[5], y = month < 3 ? year - 1 : year;
        return new Time(a[0], a[1], a[2], a[3], month, year, (y + y / 4 - y / 100 + y / 400 + MONTH_KEY[month - 1] + a[3]) % 7);
    }
}
