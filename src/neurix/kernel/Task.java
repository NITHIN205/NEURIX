package neurix.kernel;

import neurix.hw.Clock;
import neurix.hw.Interrupts;
import neurix.hw.Native;

/** A thread. Its stack is an ordinary Java array, so the garbage collector frees it once the task is gone. */
public final class Task {
    static final int STACK_WORDS = 16384, CANARY = 0x5afec0de;
    private static int nextId;

    public final int id; public final String name; public final boolean system;
    final Runnable body; final int[] stack;
    public int sp; volatile boolean ready = true, dead, sleepsForever; volatile int wakeAt;
    long cycles, seen; public int permille;

    /** The boot code becomes the idle task, on the stack it already has. */
    Task() { id = nextId++; name = "idle"; system = true; body = null; stack = null; }

    Task(String name, Runnable body, boolean system) {
        this.name = name; this.body = body; this.system = system;
        stack = new int[STACK_WORDS]; stack[0] = CANARY;
        int at = STACK_WORDS - 8 - Interrupts.WORDS;                    // lay it out like an interrupted thread
        stack[at + 1] = stack[at + 2] = stack[at + 3] = stack[at + 4] = 0x10;
        stack[at + Interrupts.EIP] = Native.taskEntry(); stack[at + Interrupts.CS] = 8; stack[at + Interrupts.FLAGS] = 0x202;
        sp = Native.addressOf(stack) + 12 + at * 4;
        int state = Native.irqSave(); id = nextId++; Native.irqRestore(state);
    }
    public int stackTop() { return stack == null ? Native.bootStackTop() : Native.addressOf(stack) + 12 + STACK_WORDS * 4; }
    boolean overflowed() { return stack != null && stack[0] != CANARY; }
    boolean runnable() {
        if (!ready && !sleepsForever && Clock.ticks - wakeAt >= 0) ready = true;
        return ready;
    }
    public boolean isRunning() { return ready; }
    public boolean isAlive() { return !dead; }
}
