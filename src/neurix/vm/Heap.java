package neurix.vm;

import neurix.hw.Native;
import neurix.kernel.Scheduler;
import neurix.kernel.Task;

/**
 * The Java heap and its garbage collector (mark and sweep; objects never move).
 *
 * Every block is: class pointer (0 = free), size with the mark in bit 0, then the fields. A bitmap records where
 * objects start, so the collector can tell whether a number found on a thread's stack is really a reference.
 * All of this runs with interrupts off, and nothing in here may allocate.
 */
public final class Heap {
    private static final int MARK_STACK = 1 << 16, BIG = 32768;
    private static int start, end, bitmap, markStack, marks;
    private static int bump, bumpEnd, free, sinceGc, limit;
    private static boolean overflow;
    private static OutOfMemoryError outOfMemory;
    public static int total, used, collections;

    public static void init(int from, int to) {
        markStack = from + 15 & ~15;
        bitmap = markStack + MARK_STACK * 4;
        int bits = (to - bitmap >>> 7) + 4 & ~3;                        // one bit per 16 bytes
        Native.fillWords(bitmap, 0, bits / 4);
        start = bitmap + bits + 15 & ~15; end = to & ~15;
        total = end - start; limit = Math.min(total / 4, 24 << 20);
        block(start, end - start, 0); free = start;
        outOfMemory = new OutOfMemoryError("the heap is full");
    }
    private static void block(int p, int size, int next) { Native.poke(p, 0); Native.poke(p + 4, size); Native.poke(p + 8, next); }

    /** Objects have length -1; arrays store their length after the header. */
    static Object allocate(int klass, int bytes, int length) {
        int size = bytes + 15 & ~15, state = Native.irqSave();
        int p = sinceGc + size > limit && sinceGc > 0 ? 0 : take(size);
        if (p == 0) { Native.collectGarbage(); p = take(size); }
        if (p == 0) { Native.irqRestore(state); throw outOfMemory; }
        sinceGc += size; used += size;
        Native.fillWords(p + 8, 0, (size >> 2) - 2);
        Native.poke(p, klass); Native.poke(p + 4, size);
        if (length >= 0) Native.poke(p + 8, length);
        int bit = p - start >>> 4, word = bitmap + (bit >>> 5) * 4;
        Native.poke(word, Native.peek(word) | 1 << (bit & 31));
        Native.irqRestore(state);
        return Native.objectAt(p);
    }
    private static int take(int size) {
        if (size <= bumpEnd - bump) { int p = bump; bump += size; if (bump < bumpEnd) block(bump, bumpEnd - bump, 0); return p; }
        int prev = 0;
        for (int b = free; b != 0; prev = b, b = Native.peek(b + 8)) {
            int n = Native.peek(b + 4);
            if (n < size) continue;
            if (size >= BIG && n > size) { Native.poke(b + 4, n - size); return b + n - size; }     // big objects come off the tail
            int next = Native.peek(b + 8);
            if (prev == 0) free = next; else Native.poke(prev + 8, next);
            bump = b + size; bumpEnd = b + n;                            // small ones are carved off one after another
            if (bump < bumpEnd) block(bump, bumpEnd - bump, 0);
            return b;
        }
        return 0;
    }

    /** Collects now, and returns how many bytes that freed. */
    public static int collectNow() {
        int state = Native.irqSave(), before = used;
        Native.collectGarbage();
        int freed = before - used; Native.irqRestore(state); return freed;
    }
    /** Called through boot/runtime.h, which first saves all registers on the stack at sp. */
    static void collect(int sp) {
        marks = 0; overflow = false; collections++;
        for (int a = Native.rootsStart(); a < Native.rootsEnd(); a += 4) mark(Native.peek(a));
        if (Scheduler.current == null) scanStack(sp, Native.bootStackTop());        // still booting
        for (int i = 0; i < Scheduler.tasks.length; i++) {
            Task t = Scheduler.tasks[i];
            if (t != null) scanStack(t == Scheduler.current ? sp : t.sp, t.stackTop());
        }
        drain();
        while (overflow) {                                              // the mark stack filled up: look for what it missed
            overflow = false;
            for (int p = start; p < end; p += Native.peek(p + 4) & ~15) if (Native.peek(p) != 0 && (Native.peek(p + 4) & 1) != 0) children(p);
            drain();
        }
        sweep();
    }
    private static void scanStack(int from, int to) {
        for (int a = from & ~3; a < to; a += 4) {
            int p = Native.peek(a);
            if (p < start || p >= end) continue;
            int bit = p - start >>> 4, word = bit >>> 5;                 // may point inside an object: find where it starts
            int bits = Native.peek(bitmap + word * 4) & -1 >>> 31 - (bit & 31);
            while (bits == 0 && word > 0) bits = Native.peek(bitmap + --word * 4);
            if (bits == 0) continue;
            int top = 31; while (bits > 0) { bits <<= 1; top--; }
            int o = start + (word * 32 + top) * 16;
            if (p < o + (Native.peek(o + 4) & ~15)) mark(o);
        }
    }
    private static void mark(int p) {
        if (p < start || p >= end) return;                              // null, or a string literal inside the kernel image
        int size = Native.peek(p + 4);
        if ((size & 1) != 0) return;
        Native.poke(p + 4, size | 1);
        int klass = Native.peek(p), kind = Native.peek(klass + VM.KIND);
        if (kind == 1 || kind == 0 && Native.peek(klass + VM.REF_COUNT) == 0) return;
        if (marks == MARK_STACK) overflow = true; else Native.poke(markStack + marks++ * 4, p);
    }
    private static void drain() { while (marks > 0) children(Native.peek(markStack + --marks * 4)); }
    private static void children(int p) {
        int klass = Native.peek(p), kind = Native.peek(klass + VM.KIND);
        if (kind == 2) for (int i = Native.peek(p + 8), a = p + 12; i > 0; i--, a += 4) mark(Native.peek(a));
        else if (kind == 0) for (int i = Native.peek(klass + VM.REF_COUNT), r = Native.peek(klass + VM.REFS); i > 0; i--, r += 4) mark(Native.peek(p + Native.peek(r)));
    }
    private static void sweep() {
        int run = 0, last = 0, busy = 0;
        free = 0; bump = bumpEnd = 0;
        for (int p = start, size; p < end; p += size) {
            int head = Native.peek(p + 4); size = head & ~15;
            if (Native.peek(p) != 0 && (head & 1) != 0) {
                Native.poke(p + 4, size); busy += size;
                if (run != 0) { last = release(run, p, last); run = 0; }
            } else {
                if (Native.peek(p) != 0) { int bit = p - start >>> 4, word = bitmap + (bit >>> 5) * 4; Native.poke(word, Native.peek(word) & ~(1 << (bit & 31))); }
                if (run == 0) run = p;
            }
        }
        if (run != 0) release(run, end, last);
        used = busy; sinceGc = 0;
    }
    private static int release(int from, int to, int last) {
        block(from, to - from, 0);
        if (to - from < 64) return last;                                // too small to list until its neighbours free up
        if (last == 0) free = from; else Native.poke(last + 8, from);
        return from;
    }
}
