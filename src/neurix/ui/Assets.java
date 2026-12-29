package neurix.ui;

import neurix.hw.Native;

/** Reads the fonts and icons that tools/Bake.java packed into the kernel image. */
public final class Assets {
    private static int at;
    private static int next() { int v = Native.peek(at); at += 4; return v; }
    private static int[] ints(int n) { int[] a = new int[n]; Native.copyWords(Native.addressOf(a) + 12, at, n); at += n * 4; return a; }
    private static Font font() {
        int height = next(), ascent = next(); int[] glyphs = ints(95 * 6);
        byte[] px = new byte[next()]; Native.moveBytes(Native.addressOf(px) + 12, at, px.length); at += px.length + 3 & ~3;
        return new Font(height, ascent, glyphs, px);
    }
    private static Icon icon() { int w = next(), h = next(); return new Icon(w, h, ints(w * h)); }

    public static void load() {
        at = Native.assets();
        Font.UI = font(); Font.BOLD = font(); Font.SMALL = font(); Font.TITLE = font(); Font.MONO = font();
        Icon.LOGO = icon(); Icon.LOGO_SMALL = icon();
        Icon.TERMINAL = icon(); Icon.TERMINAL_SMALL = icon(); Icon.MONITOR = icon(); Icon.MONITOR_SMALL = icon();
        Icon.SETTINGS = icon(); Icon.SETTINGS_SMALL = icon(); Icon.ABOUT = icon(); Icon.ABOUT_SMALL = icon();
        Icon.ARROW = icon(); Icon.RESIZE_EW = icon(); Icon.RESIZE_NS = icon(); Icon.RESIZE_NWSE = icon(); Icon.RESIZE_NESW = icon();
        Icon.CLOSE = icon(); Icon.MINIMIZE = icon(); Icon.MAXIMIZE = icon(); Icon.RESTORE = icon(); Icon.POWER = icon(); Icon.RESTART = icon();
    }
}
