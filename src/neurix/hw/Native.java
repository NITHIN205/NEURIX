package neurix.hw;

/** What Java cannot do by itself. Each method is one or two machine instructions in boot/runtime.h. */
public final class Native {
    public static native int in8(int port);
    public static native void out8(int port, int v);
    public static native void out16(int port, int v);
    public static native int in32(int port);
    public static native void out32(int port, int v);

    public static native int peek8(int address);
    public static native void poke8(int address, int v);
    public static native void poke16(int address, int v);
    public static native int peek(int address);
    public static native void poke(int address, int v);
    public static native void copyWords(int to, int from, int count);
    public static native void fillWords(int to, int v, int count);
    public static native void moveBytes(int to, int from, int count);
    public static native int addressOf(Object o);
    public static native Object objectAt(int address);

    /** Turns interrupts off and returns the old state for irqRestore. */
    public static native int irqSave();
    public static native void irqRestore(int state);
    public static native void waitForInterrupt();
    public static native void yield();
    public static native void breakpoint();
    public static native long timestamp();
    public static native int cpuid(int leaf, int register);
    public static native int faultAddress();
    public static native void loadGdt(int address);
    public static native void loadIdt(int address);
    public static native void enablePaging(int directory);
    public static native void collectGarbage();

    public static native int interruptStub(int vector);
    public static native int taskEntry();
    public static native int heapStart();
    public static native int rootsStart();
    public static native int rootsEnd();
    public static native int assets();
    public static native int bootStackTop();
}
