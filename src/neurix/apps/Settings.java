package neurix.apps;

import neurix.ui.*;

public final class Settings extends Window {
    private static final int W = 144, H = 92, SWITCH = 8;
    private final int[][] previews = new int[Wallpaper.NAMES.length][W * H]; private int hover = -1;
    public Settings() {
        super(App.SETTINGS, "Settings", 512, 344); fixed = true;
        for (int i = 0; i < previews.length; i++) Wallpaper.render(previews[i], W, H, i);
    }
    /** Controls: 0-2 wallpapers, 3-7 accents, 8 the clock switch. */
    private static Rect control(int i) { return i < 3 ? new Rect(22 + i * (W + 18), 50, W, H) : i < SWITCH ? new Rect(22 + (i - 3) * 46, 224, 32, 32) : new Rect(444, 290, 46, 26); }

    protected void paint(Graphics g, Rect c) {
        int x = c.x(), y = c.y();
        g.text(Font.BOLD, x + 22, y + 20, "Wallpaper", Theme.TEXT);
        for (int i = 0; i < 3; i++) {
            Rect r = control(i).move(x, y); boolean on = Theme.wallpaper == i; Rect ring = r.grow(on ? 4 : 3);
            if (on || hover == i) g.round(ring.x(), ring.y(), ring.w(), ring.h(), 5, on ? Theme.accent() : Theme.LINE);
            g.image(r.x(), r.y(), previews[i], W, H);
            g.text(Font.UI, r.x(), r.y() + H + 9, Wallpaper.NAMES[i], on ? Theme.TEXT : Theme.DIM);
        }
        g.text(Font.BOLD, x + 22, y + 194, "Accent colour", Theme.TEXT);
        for (int i = 0; i < Theme.ACCENTS.length; i++) {
            Rect r = control(3 + i).move(x, y);
            if (Theme.accentIndex == i) { g.round(r.x() - 4, r.y() - 4, 40, 40, 16, Theme.TEXT); g.round(r.x() - 2, r.y() - 2, 36, 36, 16, Theme.BACK); }
            else if (hover == 3 + i) g.round(r.x() - 3, r.y() - 3, 38, 38, 16, Theme.LINE);
            g.round(r.x(), r.y(), 32, 32, 16, Theme.ACCENTS[i]);
        }
        Rect s = control(SWITCH).move(x, y); boolean on = Theme.clock12;
        g.text(Font.BOLD, x + 22, y + 284, "12-hour clock", Theme.TEXT); g.text(Font.SMALL, x + 22, y + 304, "Show the time as 7:30 PM instead of 19:30", Theme.DIM);
        g.round(s.x(), s.y(), s.w(), s.h(), 13, on ? Theme.accent() : Theme.LINE); g.round(s.x() + (on ? 23 : 3), s.y() + 3, 20, 20, 10, on ? Theme.INK : Theme.TEXT);
    }
    protected void mouse(int type, int x, int y, int wheel) {
        int at = -1; for (int i = 0; i <= SWITCH; i++) if (control(i).contains(x, y)) at = i;
        if (at != hover) { hover = at; redraw(); }
        if (type != DOWN || at < 0) return;
        if (at < 3) { if (at != Theme.wallpaper) Desktop.setWallpaper(at); return; }
        if (at < SWITCH) Theme.accentIndex = at - 3; else Theme.clock12 = !Theme.clock12;
        Desktop.damageAll();
    }
}
