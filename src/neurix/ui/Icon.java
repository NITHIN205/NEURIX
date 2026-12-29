package neurix.ui;

/** A picture with transparency, stored as ARGB. */
public final class Icon {
    public static Icon LOGO, LOGO_SMALL, TERMINAL, TERMINAL_SMALL, MONITOR, MONITOR_SMALL, SETTINGS, SETTINGS_SMALL, ABOUT, ABOUT_SMALL;
    public static Icon ARROW, RESIZE_EW, RESIZE_NS, RESIZE_NWSE, RESIZE_NESW, CLOSE, MINIMIZE, MAXIMIZE, RESTORE, POWER, RESTART;

    final int w, h; final int[] argb;
    Icon(int w, int h, int[] argb) { this.w = w; this.h = h; this.argb = argb; }
}
