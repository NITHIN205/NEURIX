package neurix.vm;

import neurix.hw.Native;

/** Runtime support called by compiled code: creating objects and throwing the standard exceptions. */
public final class VM {
    /** Offsets in a class record; see Aot.emitClass. */
    static final int KIND = 4, SIZE = 8, SHIFT = 12, REF_COUNT = 16, REFS = 20, NAME = 24;

    static Object newObject(int klass) { return Heap.allocate(klass, Native.peek(klass + SIZE), -1); }
    static Object newArray(int klass, int n) {
        if (n < 0) throw new NegativeArraySizeException();
        int shift = Native.peek(klass + SHIFT);
        if (n > 0x7fffff00 >> shift) throw new OutOfMemoryError("array is too large");
        return Heap.allocate(klass, 12 + (n << shift), n);
    }
    static Object newArray2(int klass, int inner, int n, int m) {
        Object a = newArray(klass, n);
        for (int i = 0; i < n; i++) { Object row = newArray(inner, m); Native.poke(Native.addressOf(a) + 12 + i * 4, Native.addressOf(row)); }
        return a;
    }
    static Object cloneArray(Object a) {
        int p = Native.addressOf(a), klass = Native.peek(p), n = Native.peek(p + 8);
        Object b = newArray(klass, n);
        Native.moveBytes(Native.addressOf(b) + 12, p + 12, n << Native.peek(klass + SHIFT));
        return b;
    }
    public static void copyArray(Object from, int at, Object to, int dest, int n) {
        if (from == null || to == null) throw new NullPointerException();
        int a = Native.addressOf(from), b = Native.addressOf(to);
        if (Native.peek(a) != Native.peek(b)) throw new IllegalArgumentException("arrays differ in type");
        if (n < 0 || at < 0 || dest < 0 || at > Native.peek(a + 8) - n || dest > Native.peek(b + 8) - n) throw new ArrayIndexOutOfBoundsException();
        int s = Native.peek(Native.peek(a) + SHIFT);
        a += 12 + (at << s); b += 12 + (dest << s);
        if (s == 2 && from != to) Native.copyWords(b, a, n);
        else Native.moveBytes(b, a, n << s);
    }
    public static String className(Object o) { return (String) Native.objectAt(Native.peek(Native.peek(Native.addressOf(o)) + NAME)); }

    static void throwNull() { throw new NullPointerException(); }
    static void throwBounds(int i, int n) { throw new ArrayIndexOutOfBoundsException("index " + i + ", length " + n); }
    static void throwDivide() { throw new ArithmeticException("division by zero"); }
    static void throwCast() { throw new ClassCastException(); }
}
