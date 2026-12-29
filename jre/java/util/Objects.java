package java.util;

public final class Objects {
    public static <T> T requireNonNull(T o) { if (o == null) throw new NullPointerException(); return o; }
}
