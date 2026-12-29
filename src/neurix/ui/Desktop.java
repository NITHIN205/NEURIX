package neurix.ui;

import java.util.ArrayList;
import neurix.hw.*;
import neurix.kernel.Scheduler;

/** The desktop: window manager, taskbar, launcher and compositor. Only damaged rectangles are redrawn. */
public final class Desktop {
    private static final int MAX_WINDOWS = 16, ROWS = 6;                 // launcher rows: the apps, Restart, Shut down
    private static final String[] MONTHS = { "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec" }, DAYS = { "Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat" };
    private static final ArrayList<Window> windows = new ArrayList<>(), order = new ArrayList<>();     // stacking order (last is on top); taskbar order
    private static final ArrayList<Rect> dirty = new ArrayList<>();
    private static Graphics g; private static int width, height; private static int[] wallpaper;
    private static int mx, my, buttons, menuRow = -1, cascade; private static boolean menuOpen, farewell;
    private static Icon cursor; private static Clock.Time time;
    private static volatile App wanted;

    // ---- called by apps ----
    public static void damage(Rect r) {
        r = r.and(g.bounds());
        if (r.isEmpty()) return;
        for (int i = 0; i < dirty.size(); i++) if (dirty.get(i).overlaps(r)) { r = r.or(dirty.get(i)); dirty.remove(i); i = -1; }      // merge overlaps
        if (dirty.size() == 24) while (!dirty.isEmpty()) r = r.or(dirty.remove(0));
        dirty.add(r);
    }
    public static void damageAll() { damage(g.bounds()); }
    /** Opens an app from any thread. */
    public static void request(App a) { wanted = a; wake(); }
    public static void wake() { if (Input.listener != null) Scheduler.wake(Input.listener); }
    public static void setWallpaper(int k) { Theme.wallpaper = k; Wallpaper.render(wallpaper, width, height, k); damageAll(); }
    static Window top() { Window w = windows.isEmpty() ? null : windows.get(windows.size() - 1); return w == null || w.minimized ? null : w; }

    // ---- windows ----
    private static Rect shadowed(Rect r) { return new Rect(r.x() - 28, r.y() - 20, r.w() + 56, r.h() + 58); }
    private static Rect taskbar() { return new Rect(0, height - Theme.TASKBAR, width, Theme.TASKBAR); }
    private static void damage(Window w) { if (!w.minimized) damage(shadowed(w.frame)); }

    public static void show(Window w) {
        if (windows.size() == MAX_WINDOWS) { w.closed(); return; }
        int area = height - Theme.TASKBAR, ww = Math.min(w.frame.w(), width - 40), hh = Math.min(w.frame.h(), area - 40), off = cascade++ % 6 * 30 - 60;
        w.frame = new Rect(clamp((width - ww) / 2 + off + 40, 0, width - ww), clamp((area - hh) / 2 + off, 0, area - hh), ww, hh);
        order.add(w);
        Window old = top(); windows.add(w);
        if (old != null) damage(old);
        damage(w); damage(taskbar()); w.resized();
    }
    public static boolean focus(App a) { for (Window w : windows) if (w.app == a) { raise(w); return true; } return false; }
    private static void raise(Window w) {
        Window old = top();
        windows.remove(w); windows.add(w); w.minimized = false;
        if (old != null && old != w) damage(old);
        damage(w); damage(taskbar());
    }
    private static void minimize(Window w) {                             // minimized windows sink to the bottom
        damage(w); w.minimized = true; windows.remove(w); windows.add(0, w);
        if (top() != null) damage(top());
        damage(taskbar());
    }
    private static void place(Window w, Rect r) { damage(w); w.frame = r; damage(w); w.resized(); }
    private static void toggleMaximized(Window w) {
        if (w.fixed) return;
        w.maximized = !w.maximized;
        if (w.maximized) { w.restore = w.frame; place(w, new Rect(0, 0, width, height - Theme.TASKBAR)); } else place(w, w.restore);
    }
    public static void close(Window w) {
        damage(w);
        if (grabbed == w) { grab = NONE; grabbed = null; }
        if (hoverWindow == w) { hoverWindow = null; hoverButton = -1; }
        w.closed(); windows.remove(w); order.remove(w);
        if (top() != null) damage(top());
        damage(taskbar());
    }

    // ---- layout, shared by painting and hit testing ----
    /** Buttons: 0 close, 1 maximize, 2 minimize. */
    private static Rect button(Window w, int i) {
        int slot = w.fixed && i == 2 ? 1 : i;                            // no maximize button: close the gap
        return w.fixed && i == 1 ? new Rect(0, 0, 0, 0) : new Rect(w.frame.x() + w.frame.w() - 34 * (slot + 1) - 4, w.frame.y() + 4, 32, Theme.TITLE_BAR - 8);
    }
    private static Rect startButton() { return new Rect(8, height - Theme.TASKBAR + 5, 44, Theme.TASKBAR - 10); }
    private static Rect taskButton(int i) { int w = Math.min(168, (width - 172) / Math.max(order.size(), 1)); return new Rect(60 + i * w, height - Theme.TASKBAR + 5, w - 6, Theme.TASKBAR - 10); }
    private static Rect menu() { int h = 73 + App.ALL.length * 52; return new Rect(8, height - Theme.TASKBAR - h - 8, 292, h); }
    private static Rect menuRow(int i) {
        Rect m = menu(); int half = (m.w() - 22) / 2, k = i - App.ALL.length;
        return k < 0 ? new Rect(m.x() + 8, m.y() + 8 + i * 52, m.w() - 16, 50) : new Rect(m.x() + 8 + k * (half + 6), m.y() + m.h() - 46, half, 38);
    }
    private static Rect desktopIcon(int i) { return new Rect(16, 20 + i * 98, 100, 90); }
    private static boolean over(Rect r) { return r.contains(mx, my); }
    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(v, hi)); }

    // ---- painting ----
    private static void paint(Window w) {
        Rect r = w.frame; boolean focused = top() == w; int radius = w.maximized ? 0 : Theme.RADIUS, bar = Theme.TITLE_BAR;
        if (!w.maximized) { g.shadow(r); g.round(r.x() - 1, r.y() - 1, r.w() + 2, r.h() + 2, Theme.RADIUS + 1, Graphics.ALL, 0x0b0e16, 150); }
        g.round(r.x(), r.y(), r.w(), bar, radius, Graphics.TOP, focused ? Theme.BAR : 0x1e2433, 255);
        g.round(r.x(), r.y() + bar, r.w(), r.h() - bar, radius, Graphics.BOTTOM, w.back, 255);
        g.icon(r.x() + 9, r.y() + 6, w.app.small);
        g.textFit(Font.BOLD, r.x() + 39, r.y() + (bar - Font.BOLD.height) / 2, r.w() - 153, w.title, focused ? Theme.TEXT : Theme.DIM);
        for (int i = 0; i < 3; i++) {
            if (i == 1 && w.fixed) continue;
            Rect b = button(w, i);
            if (hoverWindow == w && hoverButton == i) g.round(b.x(), b.y(), b.w(), b.h(), 6, i == 0 ? Theme.RED : Theme.LINE);
            g.icon(b.x() + 8, b.y() + 5, i == 0 ? Icon.CLOSE : i == 2 ? Icon.MINIMIZE : w.maximized ? Icon.RESTORE : Icon.MAXIMIZE);
        }
        Rect saved = g.clip(), c = w.content(), inner = saved.and(c);
        if (inner.isEmpty()) return;
        g.clip(inner); w.paint(g, c); g.clip(saved);
    }
    private static void paintTaskbar() {
        int y = height - Theme.TASKBAR;
        g.fill(0, y, width, Theme.TASKBAR, Theme.INK, 232);
        Rect b = startButton();
        if (menuOpen || over(b)) g.round(b.x(), b.y(), b.w(), b.h(), 8, Theme.RAISED);
        g.icon(b.x() + 9, b.y() + 5, Icon.LOGO_SMALL);
        for (int i = 0; i < order.size(); i++) {
            Window w = order.get(i); boolean focused = top() == w; b = taskButton(i);
            if (focused || hoverTask == i) g.round(b.x(), b.y(), b.w(), b.h(), 8, focused ? Theme.RAISED : Theme.BAR);
            g.icon(b.x() + 8, b.y() + 7, w.app.small);
            if (b.w() > 70) g.textFit(Font.UI, b.x() + 38, b.y() + (b.h() - Font.UI.height) / 2, b.w() - 46, w.title, w.minimized ? Theme.DIM : Theme.TEXT);
            if (focused) g.round(b.x() + 8, b.y() + b.h() - 3, 22, 3, 1, Theme.accent());
        }
        String clock = Theme.clock12 ? (time.hour() + 11) % 12 + 1 + ":" + Text.two(time.min()) + (time.hour() < 12 ? " AM" : " PM") : Text.two(time.hour()) + ":" + Text.two(time.min());
        g.textRight(Font.BOLD, width - 14, y + 7, clock, Theme.TEXT);
        g.textRight(Font.SMALL, width - 14, y + 25, DAYS[time.weekday()] + " " + time.day() + " " + MONTHS[time.month() - 1], Theme.DIM);
    }
    private static void paintMenu() {
        Rect m = menu(); int apps = App.ALL.length;
        g.shadow(m); g.round(m.x(), m.y(), m.w(), m.h(), 12, Theme.BACK);
        for (int i = 0; i < ROWS; i++) {
            Rect r = menuRow(i);
            if (menuRow == i) g.round(r.x(), r.y(), r.w(), r.h(), 8, Theme.RAISED);
            if (i < apps) {
                g.icon(r.x() + 12, r.y() + 14, App.ALL[i].small);
                g.text(Font.BOLD, r.x() + 48, r.y() + 8, App.ALL[i].name, Theme.TEXT); g.text(Font.SMALL, r.x() + 48, r.y() + 27, App.ALL[i].about, Theme.DIM);
            } else {
                g.icon(r.x() + 12, r.y() + 11, i == apps ? Icon.RESTART : Icon.POWER);
                g.text(Font.UI, r.x() + 36, r.y() + (r.h() - Font.UI.height) / 2, i == apps ? "Restart" : "Shut down", Theme.TEXT);
            }
        }
        g.fill(m.x() + 16, m.y() + m.h() - 54, m.w() - 32, 1, Theme.LINE);
    }
    private static void paintIcon(int i) {
        Rect r = desktopIcon(i); App a = App.ALL[i]; int x = r.x() + (r.w() - Font.BOLD.width(a.name)) / 2, y = r.y() + 64;
        if (selectedIcon == i || hoverIcon == i) g.round(r.x(), r.y(), r.w(), r.h(), 10, Graphics.ALL, 0xffffff, selectedIcon == i ? 56 : 28);
        g.icon(r.x() + (r.w() - 48) / 2, r.y() + 10, a.icon);
        g.text(Font.BOLD, x + 1, y + 1, a.name, 0x0b0e16); g.text(Font.BOLD, x, y, a.name, 0xffffff);
    }
    private static void compose(Rect r) {
        g.clip(r);
        int first = -1;                                                  // the topmost window that hides everything below
        for (int i = windows.size() - 1; i >= 0 && first < 0; i--) {
            Window w = windows.get(i); if (w.minimized) break;
            Rect f = w.frame, solid = w.maximized ? f : new Rect(f.x(), f.y() + 12, f.w(), f.h() - 24);
            if (solid.contains(r)) first = i;
        }
        if (first < 0) {
            g.image(0, 0, wallpaper, width, height);
            for (int i = 0; i < App.ALL.length; i++) if (desktopIcon(i).overlaps(r)) paintIcon(i);
        }
        for (int i = Math.max(first, 0); i < windows.size(); i++) { Window w = windows.get(i); if (!w.minimized && shadowed(w.frame).overlaps(r)) paint(w); }
        if (taskbar().overlaps(r)) paintTaskbar();
        if (menuOpen) paintMenu();
        if (farewell) {
            String s = "It is now safe to turn off this computer.";
            g.fill(0, 0, width, height, Theme.INK); g.text(Font.TITLE, (width - Font.TITLE.width(s)) / 2, height / 2 - 16, s, Theme.TEXT);
        } else { int hot = cursor == Icon.ARROW ? 2 : 12; g.icon(mx - hot, my - hot, cursor); }
        g.flush(r);
    }

    // ---- input ----
    private static final int NONE = 0, MOVING = 1, SIZING = 2, CONTENT = 3, LEFT = 1, RIGHT = 2, UPPER = 4, LOWER = 8;
    private static int grab, edges, grabX, grabY; private static Window grabbed; private static Rect grabFrame;
    private static int hoverButton = -1, hoverTask = -1, hoverIcon = -1, selectedIcon = -1; private static Window hoverWindow; private static boolean hoverStart;
    private static int lastClick, lastX, lastY;

    private static void shutDown(boolean restart) { if (restart) Machine.reboot(); Machine.powerOff(); farewell = true; damageAll(); }
    private static void setMenu(boolean open) { menuOpen = open; menuRow = -1; damage(shadowed(menu())); damage(taskbar()); }
    private static void choose(int row) { setMenu(false); if (row < App.ALL.length) App.ALL[row].open(); else shutDown(row == App.ALL.length); }
    private static Window windowAt(int x, int y) {
        if (y >= height - Theme.TASKBAR) return null;
        for (int i = windows.size() - 1; i >= 0; i--) { Window w = windows.get(i); if (!w.minimized && w.frame.grow(w.fixed || w.maximized ? 0 : 5).contains(x, y)) return w; }
        return null;
    }
    private static int edgesAt(Window w, int x, int y) {
        if (w == null || w.fixed || w.maximized) return 0;
        Rect r = w.frame; int right = r.x() + r.w(), bottom = r.y() + r.h();
        boolean side = x < r.x() + 3 || x >= right - 3, flat = y < r.y() + 3 || y >= bottom - 3;
        if (!side && !flat) return 0;
        int rx = flat ? 14 : 3, ry = side ? 14 : 3;                      // corners are easier to grab
        return (x < r.x() + rx ? LEFT : x >= right - rx ? RIGHT : 0) | (y < r.y() + ry ? UPPER : y >= bottom - ry ? LOWER : 0);
    }
    private static void send(Window w, int type, int wheel) { Rect c = w.content(); w.mouse(type, mx - c.x(), my - c.y(), wheel); }
    private static Rect pointer() { return new Rect(mx - 13, my - 13, 40, 40); }

    private static void hover() {
        int button = -1, task = -1, icon = -1, row = menuRow; Window w = null; boolean inMenu = menuOpen && over(menu());
        if (inMenu) { for (int i = 0; i < ROWS; i++) if (over(menuRow(i))) row = i; }
        else if (over(taskbar())) { for (int i = 0; i < order.size(); i++) if (over(taskButton(i))) task = i; }
        else if ((w = windowAt(mx, my)) != null) { for (int i = 0; i < 3; i++) if (over(button(w, i))) button = i; }
        else for (int i = 0; i < App.ALL.length; i++) if (over(desktopIcon(i))) icon = i;
        if (row != menuRow) { menuRow = row; damage(menu()); }
        boolean start = over(startButton());
        if (task != hoverTask || start != hoverStart) { hoverTask = task; hoverStart = start; damage(taskbar()); }
        if (icon != hoverIcon) { if (hoverIcon >= 0) damage(desktopIcon(hoverIcon)); if (icon >= 0) damage(desktopIcon(icon)); hoverIcon = icon; }
        if (w != hoverWindow || button != hoverButton) {
            if (hoverWindow != null) { damageButtons(hoverWindow); if (w != hoverWindow) hoverWindow.mouse(Window.LEAVE, -1, -1, 0); }
            if (w != null) damageButtons(w);
            hoverWindow = w; hoverButton = button;
        }
        int e = grab == SIZING ? edges : inMenu || grab != NONE || button >= 0 ? 0 : edgesAt(w, mx, my);
        Icon c = e == 0 ? Icon.ARROW : e == LEFT || e == RIGHT ? Icon.RESIZE_EW : e == UPPER || e == LOWER ? Icon.RESIZE_NS : e == (LEFT | UPPER) || e == (RIGHT | LOWER) ? Icon.RESIZE_NWSE : Icon.RESIZE_NESW;
        if (c != cursor) { cursor = c; damage(pointer()); }
    }
    private static void damageButtons(Window w) { damage(new Rect(w.frame.x() + w.frame.w() - 110, w.frame.y(), 110, Theme.TITLE_BAR)); }

    private static void press() {
        int now = Clock.millis();
        boolean twice = lastClick != 0 && now - lastClick < 450 && Math.abs(mx - lastX) < 5 && Math.abs(my - lastY) < 5;
        lastClick = twice ? 0 : now; lastX = mx; lastY = my;
        if (menuOpen) {
            if (over(menu())) { for (int i = 0; i < ROWS; i++) if (over(menuRow(i))) { choose(i); return; } return; }
            setMenu(false);
            if (over(startButton())) return;
        }
        if (over(taskbar())) {
            if (over(startButton())) { setMenu(true); return; }
            for (int i = 0; i < order.size(); i++) if (over(taskButton(i))) { Window w = order.get(i); if (w == top()) minimize(w); else raise(w); return; }
            return;
        }
        if (selectedIcon >= 0) { damage(desktopIcon(selectedIcon)); selectedIcon = -1; }
        Window w = windowAt(mx, my);
        if (w == null) {
            for (int i = 0; i < App.ALL.length; i++) if (over(desktopIcon(i))) { if (twice) App.ALL[i].open(); else { selectedIcon = i; damage(desktopIcon(i)); } }
            return;
        }
        if (w != top()) raise(w);
        if (over(button(w, 0))) { close(w); return; }
        if (over(button(w, 1))) { toggleMaximized(w); return; }
        if (over(button(w, 2))) { minimize(w); return; }
        grabbed = w; grabX = mx; grabY = my; grabFrame = w.frame; edges = edgesAt(w, mx, my);
        if (edges != 0) grab = SIZING;
        else if (my >= w.frame.y() + Theme.TITLE_BAR) { grab = CONTENT; send(w, Window.DOWN, 0); }
        else if (twice) { toggleMaximized(w); grabbed = null; }
        else grab = w.maximized ? NONE : MOVING;
    }
    private static void drag() {
        Rect r = grabFrame; int dx = mx - grabX, dy = my - grabY;
        if (grab == MOVING) { damage(grabbed); grabbed.frame = new Rect(r.x() + dx, clamp(r.y() + dy, 0, height - Theme.TASKBAR - 20), r.w(), r.h()); damage(grabbed); }
        else if (grab == CONTENT) send(grabbed, Window.MOVE, 0);
        else {
            int x = r.x(), y = r.y(), w = r.w(), h = r.h();
            if ((edges & LEFT) != 0) { w = Math.max(grabbed.minW, w - dx); x += r.w() - w; }
            if ((edges & RIGHT) != 0) w = Math.max(grabbed.minW, w + dx);
            if ((edges & UPPER) != 0) { h = clamp(h - dy, grabbed.minH, r.y() + r.h()); y += r.h() - h; }
            if ((edges & LOWER) != 0) h = Math.max(grabbed.minH, h + dy);
            place(grabbed, new Rect(x, y, w, h));
        }
    }
    private static void mouse(Input.Event e) {
        if (e.dx != 0 || e.dy != 0) {
            damage(pointer());
            mx = clamp(mx + e.dx, 0, width - 1); my = clamp(my + e.dy, 0, height - 1);
            damage(pointer());
            if (grab != NONE) drag(); else if (hoverWindow != null && !menuOpen && windowAt(mx, my) == hoverWindow) send(hoverWindow, Window.MOVE, 0);
        }
        int was = buttons; buttons = e.buttons;
        if ((buttons & 1) != 0 && (was & 1) == 0) press();
        if ((buttons & 1) == 0 && (was & 1) != 0) { if (grab == CONTENT) send(grabbed, Window.UP, 0); grab = NONE; grabbed = null; }
        if (e.wheel != 0 && !menuOpen) { Window w = windowAt(mx, my); if (w != null) send(w, Window.WHEEL, e.wheel); }
        hover();
    }
    private static void key(Input.Event e) {
        if (e.key == Input.SUPER || e.key == ' ' && (e.mods & Input.CTRL) != 0) { setMenu(!menuOpen); return; }
        if (menuOpen) {
            if (e.key == Input.ESC) setMenu(false);
            else if (e.key == '\n' && menuRow >= 0) choose(menuRow);
            else if (e.key == Input.DOWN || e.key == '\t') { menuRow = (menuRow + 1) % ROWS; damage(menu()); }
            else if (e.key == Input.UP) { menuRow = (Math.max(menuRow, 0) + ROWS - 1) % ROWS; damage(menu()); }
            return;
        }
        if (e.key == '\t' && (e.mods & (Input.ALT | Input.CTRL)) != 0) { if (!windows.isEmpty()) raise(windows.get(0)); return; }     // cycle windows
        if (e.key == Input.F4) { if ((e.mods & Input.ALT) != 0 && top() != null) close(top()); return; }
        if (top() != null) top().key(e);
    }

    /** The desktop thread. */
    public static void run() {
        g = Graphics.screen; width = g.width; height = g.height; wallpaper = new int[width * height];
        cursor = Icon.ARROW; time = Clock.now(); mx = width / 2; my = height / 2;
        setWallpaper(0);
        App.TERMINAL.open();
        Machine.log("desktop: ready after " + Clock.millis() + " ms");
        Input.Event e = new Input.Event(); int lastTick = 0, lastSecond = 0;
        while (true) {
            while (Input.poll(e)) if (!farewell) { if (e.key != 0) key(e); else mouse(e); }
            if (wanted != null) { App a = wanted; wanted = null; a.open(); }
            int now = Clock.millis();
            if (now - lastTick >= 16) { lastTick = now; for (Window w : windows) w.tick(); }
            if (now - lastSecond >= 1000) {
                lastSecond = now; int min = time.min(); time = Clock.now();
                if (min != time.min()) damage(new Rect(width - 110, height - Theme.TASKBAR, 110, Theme.TASKBAR));
            }
            if (!dirty.isEmpty()) { hover(); while (!dirty.isEmpty()) compose(dirty.remove(dirty.size() - 1)); }     // windows may have moved under the pointer
            Scheduler.sleep(8);
        }
    }
}
