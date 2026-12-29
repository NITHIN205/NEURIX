package neurix.apps;

import neurix.hw.Clock;
import neurix.kernel.*;
import neurix.ui.*;
import neurix.vm.Heap;

public final class SystemMonitor extends Window {
    private int last, scroll;
    public SystemMonitor() { super(App.MONITOR, "System Monitor", 460, 446); minW = 360; minH = 360; }

    protected void paint(Graphics g, Rect c) {
        int x = c.x() + 20, y = c.y() + 16, w = c.w() - 40, right = x + w, h = 110, accent = Theme.accent(); int[] load = Scheduler.history;
        g.text(Font.BOLD, x, y, "Processor", Theme.TEXT); g.textRight(Font.BOLD, right, y, (Scheduler.load + 5) / 10 + "%", accent);
        y += 24; g.round(x, y, w, h, 6, Theme.INK);
        for (int i = 1; i < 4; i++) g.fill(x, y + h * i / 4, w, 1, 0x242c3e);
        for (int i = 0, before = -1; i < w - 4; i++) {                   // one column per pixel, joined into a line
            int p = i * (load.length - 1) * 256 / (w - 5), k = p >> 8, f = p & 255, v = load[k] * (256 - f) + load[Math.min(k + 1, load.length - 1)] * f >> 8, top = y + h - 4 - v * (h - 10) / 1000;
            if (before < 0) before = top;
            g.fill(x + 2 + i, top, 1, y + h - 2 - top, accent, 46);
            g.fill(x + 2 + i, Math.min(before, top), 1, Math.max(2, Math.abs(before - top) + 1), accent); before = top;
        }
        y += h + 6; g.text(Font.SMALL, x, y, "2 minutes ago", Theme.DIM); g.textRight(Font.SMALL, right, y, "now", Theme.DIM);
        y += 28; g.text(Font.BOLD, x, y, "Java heap", Theme.TEXT);
        g.textRight(Font.UI, right, y, (Heap.used >> 20) + "." + (Heap.used >> 10 & 1023) * 10 / 1024 + " of " + (Heap.total >> 20) + " MB", Theme.DIM);
        y += 23; g.round(x, y, w, 8, 4, Theme.INK); g.round(x, y, Math.max(8, (Heap.used >> 10) * w / (Heap.total >> 10)), 8, 4, accent);
        y += 26; int state = right - 150;
        g.text(Font.SMALL, x, y, "ID", Theme.DIM); g.text(Font.SMALL, x + 44, y, "Thread", Theme.DIM); g.text(Font.SMALL, state, y, "State", Theme.DIM); g.textRight(Font.SMALL, right, y, "CPU", Theme.DIM);
        y += 19; g.fill(x, y, w, 1, Theme.LINE); y += 5;
        int rows = (c.y() + c.h() - 10 - y) / 23, count = 0;
        for (Task t : Scheduler.tasks) if (t != null) count++;
        scroll = Math.max(0, Math.min(scroll, count - rows));
        int at = -scroll;
        for (Task t : Scheduler.tasks) if (t != null) {
            int k = at++; if (k < 0 || k >= rows) continue;
            int ry = y + k * 23;
            g.text(Font.UI, x, ry, "" + t.id, Theme.DIM); g.text(Font.UI, x + 44, ry, t.name, Theme.TEXT);
            g.text(Font.UI, state, ry, t.isRunning() ? "Running" : "Waiting", Theme.DIM); g.textRight(Font.UI, right, ry, Text.percent(t.permille), Theme.TEXT);
        }
    }
    protected void tick() { if (Clock.millis() - last >= 1000) { last = Clock.millis(); redraw(); } }
    protected void mouse(int type, int x, int y, int wheel) { if (type == WHEEL) { scroll += wheel; redraw(); } }
}
