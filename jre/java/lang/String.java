package java.lang;

/** Text, stored as one byte per character (Latin-1). */
public final class String implements Comparable<String>, CharSequence {
    private final byte[] value;

    public String(byte[] b, int off, int n) { value = new byte[n]; System.arraycopy(b, off, value, 0, n); }
    public int length() { return value.length; }
    public boolean isEmpty() { return value.length == 0; }
    public char charAt(int i) { return (char) (value[i] & 255); }
    public String toString() { return this; }
    public String substring(int from) { return substring(from, value.length); }
    public String substring(int from, int to) {
        if (from < 0 || to > value.length || from > to) throw new StringIndexOutOfBoundsException(from + ".." + to);
        return from == 0 && to == value.length ? this : new String(value, from, to - from);
    }
    public boolean equals(Object o) {
        if (this == o) return true;
        return o instanceof String && ((String) o).value.length == value.length && startsWith((String) o);
    }
    public int hashCode() { int h = 0; for (byte b : value) h = 31 * h + (b & 255); return h; }
    public int compareTo(String o) {
        int n = Math.min(length(), o.length());
        for (int i = 0; i < n; i++) if (charAt(i) != o.charAt(i)) return charAt(i) - o.charAt(i);
        return length() - o.length();
    }
    public boolean startsWith(String p) {
        if (p.length() > length()) return false;
        for (int i = 0; i < p.length(); i++) if (value[i] != p.value[i]) return false;
        return true;
    }
    public boolean endsWith(String p) { return p.length() <= length() && substring(length() - p.length()).equals(p); }
    public int indexOf(int c) { return indexOf(c, 0); }
    public int indexOf(int c, int from) { for (int i = Math.max(from, 0); i < value.length; i++) if (charAt(i) == c) return i; return -1; }
    public int lastIndexOf(int c) { for (int i = value.length - 1; i >= 0; i--) if (charAt(i) == c) return i; return -1; }
    public String trim() {
        int a = 0, b = value.length;
        while (a < b && charAt(a) <= ' ') a++;
        while (b > a && charAt(b - 1) <= ' ') b--;
        return substring(a, b);
    }
    public static String valueOf(Object o) { return o == null ? "null" : o.toString(); }
}
