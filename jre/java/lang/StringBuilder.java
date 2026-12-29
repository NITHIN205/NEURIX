package java.lang;

public final class StringBuilder implements CharSequence {
    private byte[] b = new byte[32];
    private int n;

    public StringBuilder() {}
    public StringBuilder(String s) { append(s); }
    private void room(int more) {
        if (n + more <= b.length) return;
        byte[] x = new byte[Math.max(b.length * 2, n + more)];
        System.arraycopy(b, 0, x, 0, n); b = x;
    }
    public StringBuilder append(char c) { room(1); b[n++] = (byte) c; return this; }
    public StringBuilder append(String s) {
        if (s == null) s = "null";
        int k = s.length(); room(k);
        for (int i = 0; i < k; i++) b[n + i] = (byte) s.charAt(i);
        n += k; return this;
    }
    public StringBuilder append(Object o) { return append(String.valueOf(o)); }
    public StringBuilder append(boolean v) { return append(v ? "true" : "false"); }
    public StringBuilder append(int v) { return append((long) v); }
    public StringBuilder append(long v) {
        if (v == 0x8000000000000000L) return append("-9223372036854775808");
        if (v < 0) { append('-'); v = -v; }
        int digits = 1;
        if (v >>> 31 == 0) {                           /* the common case needs no 64-bit division */
            int x = (int) v;
            for (int t = x; t >= 10; t /= 10) digits++;
            room(digits);
            for (int i = digits; i-- > 0; x /= 10) b[n + i] = (byte) ('0' + x % 10);
        } else {
            for (long t = v; t >= 10; t /= 10) digits++;
            room(digits);
            for (int i = digits; i-- > 0; v /= 10) b[n + i] = (byte) ('0' + (int) (v % 10));
        }
        n += digits; return this;
    }
    public StringBuilder insert(int at, String s) { String tail = new String(b, at, n - at); n = at; return append(s).append(tail); }
    public StringBuilder delete(int from, int to) { String tail = new String(b, to, n - to); n = from; return append(tail); }
    public void setLength(int k) { n = k; }
    public int length() { return n; }
    public char charAt(int i) { return (char) (b[i] & 255); }
    public String toString() { return new String(b, 0, n); }
}
