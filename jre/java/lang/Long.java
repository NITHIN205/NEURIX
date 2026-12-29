package java.lang;

public final class Long {
    public static final long MAX_VALUE = 0x7fffffffffffffffL, MIN_VALUE = 0x8000000000000000L;
    public static long parseLong(String s) {
        int i = s.startsWith("-") ? 1 : 0; long v = 0;
        if (i == s.length()) throw new NumberFormatException("not a number: " + s);
        for (int k = i; k < s.length(); k++) {
            int d = s.charAt(k) - '0';
            if (d < 0 || d > 9) throw new NumberFormatException("not a number: " + s);
            if (k - i > 17) throw new NumberFormatException("number is too large: " + s);
            v = v * 10 + d;
        }
        return i == 1 ? -v : v;
    }
}
