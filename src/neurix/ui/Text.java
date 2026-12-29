package neurix.ui;

/** Small formatting helpers. */
public final class Text {
    public static String hex(int v, int digits) {
        StringBuilder b = new StringBuilder();
        for (int i = digits - 1; i >= 0; i--) b.append("0123456789abcdef".charAt(v >>> i * 4 & 15));
        return b.toString();
    }
    public static String left(String s, int width) { StringBuilder b = new StringBuilder(s); while (b.length() < width) b.append(' '); return b.toString(); }
    public static String right(String s, int width) { StringBuilder b = new StringBuilder(); for (int i = s.length(); i < width; i++) b.append(' '); return b.append(s).toString(); }
    public static String two(int v) { return v < 10 ? "0" + v : "" + v; }
    public static String percent(int permille) { return permille / 10 + "." + permille % 10 + "%"; }
    public static String duration(int seconds) { return seconds / 3600 + ":" + two(seconds / 60 % 60) + ":" + two(seconds % 60); }
}
