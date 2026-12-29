package neurix.apps;

import neurix.hw.Input;
import neurix.kernel.Scheduler;
import neurix.kernel.Task;
import neurix.hw.Native;
import neurix.ui.*;

/** Terminal window. The shell's thread writes into a grid of cells; the desktop thread repaints the lines that changed. */
public final class Terminal extends Window {
    public static final int GREY = 0, RED = 1, GREEN = 2, YELLOW = 3, BLUE = 4, MAGENTA = 5, CYAN = 6, WHITE = 7, DIM = 8, GOLD = 9;
    private static final int[] PALETTE = { 0x4a556e, 0xe8806a, 0x8cc793, 0xf2c06a, 0x7fb0e6, 0xc39be0, 0x6fc7bf, 0xd8dde8, 0x7d8aa5, 0xf9d99b };
    private static final int COLS = 200, LINES = 400, PAD = 10, CLEAN = 0x7fffffff;

    private final byte[][] text = new byte[LINES][COLS], color = new byte[LINES][COLS];     // rings, indexed by line number
    volatile int cols = 80, line, col, last;                             // line and last only ever grow
    private volatile int rows = 24, base, scroll, dirtyFrom = CLEAN, dirtyTo = -1;
    private final int[] keys = new int[128]; private volatile int keyHead, keyTail;
    /** Set by Ctrl+C; long-running commands check it. */
    volatile boolean interrupted, busy;
    private final Task task; private int blink, seenLine, seenCol, seenTop; private boolean seenFocus;

    public Terminal() {
        super(App.TERMINAL, "Terminal", 80 * Font.MONO.advance('M') + 2 * PAD, 24 * Font.MONO.height() + 2 * PAD);
        back = Theme.INK; minW = 320; minH = 170;
        task = Scheduler.start("shell", new Shell(this), false);
    }

    // ---- used by the shell thread ----
    private void mark(int from, int to) { int s = Native.irqSave(); dirtyFrom = Math.min(dirtyFrom, from); dirtyTo = Math.max(dirtyTo, to); Native.irqRestore(s); Desktop.wake(); }
    private void wipe(int l, int from) { byte[] t = text[l % LINES]; for (int i = from; i < COLS; i++) t[i] = 0; }
    private void newLine() { col = 0; if (++line > last) { wipe(line, 0); last = line; } }
    void print(String s) { print(s, WHITE); }
    void print(String s, int c) {
        int from = line;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\n') { newLine(); continue; }
            int times = ch == '\t' ? 8 - col % 8 : 1; if (ch < 32) ch = ' ';
            while (times-- > 0) { if (col >= cols) newLine(); text[line % LINES][col] = (byte) ch; color[line % LINES][col++] = (byte) c; }
        }
        mark(from, line);
    }
    void clear() { if (col != 0 || line != last) { line = last; newLine(); } base = line; scroll = 0; mark(0, CLEAN - 1); }
    void moveTo(int l, int c) { line = l; col = c; }
    void eraseBelow() { wipe(line, col); for (int l = line + 1; l <= last; l++) wipe(l, 0); mark(line, last); }
    /** Waits for a key. */
    int readKey() {
        int s = Native.irqSave();
        while (keyHead == keyTail) Scheduler.sleep(Scheduler.FOREVER);
        int k = keys[keyTail++ & 127];
        Native.irqRestore(s); return k;
    }

    // ---- used by the desktop thread ----
    private int topLine() {
        int first = Math.max(0, last - LINES + 1), top = Math.max(base, last - rows + 1);
        scroll = Math.max(0, Math.min(scroll, top - first));
        return top - scroll;
    }
    protected void paint(Graphics g, Rect c) {
        int cw = Font.MONO.advance('M'), ch = Font.MONO.height(), top = topLine(), x0 = c.x() + PAD, y0 = c.y() + PAD; Rect k = g.clip();
        int r0 = Math.max(0, (k.y() - y0) / ch), r1 = Math.min(rows - 1, (k.y() + k.h() - y0) / ch), c0 = Math.max(0, (k.x() - x0) / cw - 1), c1 = Math.min(cols - 1, (k.x() + k.w() - x0) / cw + 1);
        for (int r = r0; r <= r1 && top + r <= last; r++) {
            byte[] t = text[(top + r) % LINES], q = color[(top + r) % LINES];
            for (int i = c0; i <= c1; i++) if (t[i] > ' ') g.letter(Font.MONO, x0 + i * cw, y0 + r * ch, (char) t[i], PALETTE[q[i]]);
        }
        int row = seenLine - top, at = Math.min(seenCol, cols - 1), x = x0 + at * cw, y = y0 + row * ch;
        if (row >= 0 && row < rows) {
            if (!focused()) { g.fill(x, y, cw, 1, Theme.DIM); g.fill(x, y + ch - 1, cw, 1, Theme.DIM); g.fill(x, y, 1, ch, Theme.DIM); g.fill(x + cw - 1, y, 1, ch, Theme.DIM); }
            else if (blink % 64 < 36) { g.fill(x, y, cw, ch, Theme.accent()); byte b = text[seenLine % LINES][at]; if (b > ' ') g.letter(Font.MONO, x, y, (char) b, Theme.INK); }
        }
        if (scroll > 0) {                                                // scroll bar
            int first = Math.max(0, last - LINES + 1), total = last - first + 1, h = c.h() - 16, bar = Math.max(24, h * rows / total);
            g.round(c.x() + c.w() - 8, c.y() + 6 + (h - bar) * (top - first) / Math.max(1, total - rows), 4, bar, 2, Graphics.ALL, Theme.DIM, 160);
        }
    }
    private void damageLines(int from, int to, int top) {
        Rect c = content(); int ch = Font.MONO.height();
        from = Math.max(from - top, 0); to = Math.min(to - top, rows - 1);
        if (from <= to) Desktop.damage(new Rect(c.x(), c.y() + PAD + from * ch, c.w(), (to - from + 1) * ch));
    }
    protected void tick() {
        if (!task.isAlive()) { Desktop.close(this); return; }            // 'exit' was typed
        int s = Native.irqSave(), from = dirtyFrom, to = dirtyTo; dirtyFrom = CLEAN; dirtyTo = -1; Native.irqRestore(s);
        int top = topLine(); boolean lit = blink % 64 < 36, focus = focused();
        if (line != seenLine || col != seenCol) { blink = 0; damageLines(seenLine, seenLine, top); seenLine = line; seenCol = col; damageLines(seenLine, seenLine, top); } else blink++;
        if (focus && lit != blink % 64 < 36 || focus != seenFocus) damageLines(seenLine, seenLine, top);
        seenFocus = focus;
        if (top != seenTop) { seenTop = top; redraw(); } else if (from <= to) damageLines(from, to, top);
    }
    protected void key(Input.Event e) {
        int page = Math.max(1, rows - 2);
        if (e.key == Input.PAGE_UP) { scroll += page; return; }
        if (e.key == Input.PAGE_DOWN) { scroll = Math.max(0, scroll - page); return; }
        if ((e.mods & Input.ALT) != 0) return;
        scroll = 0;
        if (e.key == 3) { interrupted = true; if (busy) return; }
        if (keyHead - keyTail < keys.length) keys[keyHead++ & 127] = e.key;
        Scheduler.wake(task);
    }
    protected void mouse(int type, int x, int y, int wheel) { if (type == WHEEL) scroll = Math.max(0, scroll - wheel * 3); }
    protected void resized() {
        Rect c = content();
        cols = Math.max(20, Math.min(COLS, (c.w() - 2 * PAD) / Font.MONO.advance('M'))); rows = Math.max(3, Math.min(LINES / 2, (c.h() - 2 * PAD) / Font.MONO.height()));
    }
    protected void closed() { if (task.isAlive()) Scheduler.kill(task); }
}
