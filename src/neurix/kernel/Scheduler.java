package neurix.kernel;

import neurix.hw.Clock;
import neurix.hw.Machine;
import neurix.hw.Native;

/** Preemptive round-robin threads. The timer calls next() 250 times a second. */
public final class Scheduler {
    public static final int FOREVER = -1;
    public static final Task[] tasks = new Task[32];                    // slot 0 is idle, used when nothing else can run
    public static Task current;
    /** CPU use in tenths of a percent, one sample a second, newest last. */
    public static final int[] history = new int[120];
    public static int load;
    private static int slot, locks; private static long sliceStart;

    /** Loads this class. The garbage collector reads the task list, so this must happen before the first collection. */
    public static void prepare() {}

    public static void init() {
        Task idle = new Task(); tasks[0] = idle;
        sliceStart = Native.timestamp(); current = idle;
        start("housekeeper", Scheduler::housekeeper, true);
    }
    public static Task start(String name, Runnable body, boolean system) {
        Task t = new Task(name, body, system);
        int state = Native.irqSave();
        for (int i = 1; i < tasks.length; i++) if (tasks[i] == null) { tasks[i] = t; Native.irqRestore(state); return t; }
        Native.irqRestore(state);
        throw new IllegalStateException("too many threads");
    }
    /** Picks who runs next. sp is where the current task's registers were saved; returns the same for the next one. */
    public static int next(int sp) {
        if (current == null || locks > 0 && current.ready && !current.dead) return sp;
        long t = Native.timestamp();
        current.cycles += t - sliceStart; sliceStart = t; current.sp = sp;
        if (current.overflowed()) Panic.stop("Stack overflow in thread " + current.name, 0);
        int pick = 0;
        for (int i = 1; i <= tasks.length; i++) {
            int k = (slot + i) % tasks.length;
            if (k != 0 && tasks[k] != null && tasks[k].runnable()) { pick = k; break; }
        }
        slot = pick; current = tasks[pick];
        return current.sp;
    }
    /** Where every new thread begins. An exception nobody caught ends the thread, not the system. */
    static void entry() {
        Task me = current;
        try { me.body.run(); }
        catch (Throwable e) {
            Machine.log("thread " + me.name + " died: " + e);
            if (me.system) Panic.stop("The " + me.name + " thread failed: " + e, 0);
        }
        exit();
    }
    public static void sleep(int ms) {
        int state = Native.irqSave(); Task me = current;
        me.sleepsForever = ms == FOREVER;
        me.wakeAt = Clock.ticks + Math.max(1, (Math.min(ms, 7000000) * Clock.HZ + 999) / 1000);
        me.ready = false; Native.yield();
        Native.irqRestore(state);
    }
    public static void wake(Task t) { t.ready = true; }
    public static void exit() { kill(current); }
    public static void kill(Task t) {
        int state = Native.irqSave();
        for (int i = 1; i < tasks.length; i++) if (tasks[i] == t) tasks[i] = null;
        t.dead = true; t.ready = false;
        if (t == current) Native.yield();
        Native.irqRestore(state);
    }
    public static Task find(int id) { for (Task t : tasks) if (t != null && t.id == id) return t; return null; }
    /** No other thread runs between lock and unlock. Do not sleep while holding it. */
    public static void lock() { int s = Native.irqSave(); locks++; Native.irqRestore(s); }
    public static void unlock() { int s = Native.irqSave(); locks--; Native.irqRestore(s); }

    private static void housekeeper() {
        int[] d = new int[tasks.length];
        while (true) {
            sleep(1000);
            int state = Native.irqSave(), total = 0;
            for (int i = 0; i < tasks.length; i++) {
                Task t = tasks[i]; d[i] = 0;
                if (t != null) { d[i] = (int) (t.cycles - t.seen >> 14); t.seen = t.cycles; total += d[i]; }
            }
            for (int i = 0; i < tasks.length; i++) if (tasks[i] != null) tasks[i].permille = Math.min(1000, d[i] / (total / 1000 + 1));
            load = Math.max(0, Math.min(1000, 1000 - tasks[0].permille));
            System.arraycopy(history, 1, history, 0, history.length - 1); history[history.length - 1] = load;
            Native.irqRestore(state);
        }
    }
}
