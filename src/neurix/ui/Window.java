package neurix.ui;

import neurix.hw.Input;

/** Base class for app windows. Apps override paint, and whichever events they need. */
public abstract class Window {
    public static final int DOWN = 0, UP = 1, MOVE = 2, WHEEL = 3, LEAVE = 4;

    public final App app; public String title;
    protected int minW = 280, minH = 180, back = Theme.BACK; protected boolean fixed;
    Rect frame, restore; boolean minimized, maximized;                   // frame includes the title bar

    protected Window(App app, String title, int w, int h) { this.app = app; this.title = title; frame = new Rect(0, 0, w, h + Theme.TITLE_BAR); }

    /** c is the content area, in screen coordinates. */
    protected abstract void paint(Graphics g, Rect c);
    protected void key(Input.Event e) {}
    /** x and y are relative to the content area. */
    protected void mouse(int type, int x, int y, int wheel) {}
    protected void tick() {}                                             // about 60 times a second
    protected void closed() {}
    protected void resized() {}

    public final Rect content() { return new Rect(frame.x(), frame.y() + Theme.TITLE_BAR, frame.w(), frame.h() - Theme.TITLE_BAR); }
    public final void redraw() { if (!minimized) Desktop.damage(content()); }
    public final boolean focused() { return Desktop.top() == this; }
}
