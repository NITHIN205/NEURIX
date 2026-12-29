package java.lang;

public final class Integer {
    public static final int MAX_VALUE = 0x7fffffff, MIN_VALUE = 0x80000000;
    public static int parseInt(String s) {
        long v = Long.parseLong(s);
        if ((int) v != v) throw new NumberFormatException("number is too large: " + s);
        return (int) v;
    }
}
