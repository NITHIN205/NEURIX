package neurix.ui;

/** Colours and sizes shared by the desktop and every app, and the user's settings. */
public final class Theme {
    public static final int BACK = 0x1b2130, BAR = 0x232a3b, RAISED = 0x2c3549, LINE = 0x36405a, TEXT = 0xe6e9f0, DIM = 0x9aa6be, RED = 0xd9694f, INK = 0x141925;
    public static final int TITLE_BAR = 34, TASKBAR = 46, RADIUS = 10;
    public static final int[] ACCENTS = { 0xf2a65a, 0x6fc7bf, 0x7fb0e6, 0xe58fb0, 0xa8cf7a };
    public static int accentIndex, wallpaper; public static boolean clock12;
    public static int accent() { return ACCENTS[accentIndex]; }
}
