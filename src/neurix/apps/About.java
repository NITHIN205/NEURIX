package neurix.apps;

import neurix.Config;
import neurix.hw.*;
import neurix.ui.*;

public final class About extends Window {
    private static final String[] LABELS = { "Processor", "Memory", "Display", "Kernel", "Uptime" };
    private final String cpu = Machine.cpuName(); private int last;
    public About() { super(App.ABOUT, "About", 440, 284); fixed = true; }

    protected void paint(Graphics g, Rect c) {
        int x = c.x() + 26, y = c.y() + 22;
        g.icon(x - 6, y - 6, Icon.LOGO);
        g.text(Font.TITLE, x + 108, y + 14, Config.NAME, Theme.TEXT); g.text(Font.UI, x + 108, y + 50, "Version " + Config.VERSION, Theme.DIM);
        String[] values = { cpu, (Machine.ramKb + 1024) / 1024 + " MB", g.width + " x " + g.height, "32-bit x86, written in Java", Text.duration(Clock.seconds()) };
        for (int i = 0; i < LABELS.length; i++) { g.text(Font.UI, x, y + 108 + i * 27, LABELS[i], Theme.DIM); g.textFit(Font.UI, x + 108, y + 108 + i * 27, c.w() - 154, values[i], Theme.TEXT); }
    }
    protected void tick() { if (Clock.seconds() != last) { last = Clock.seconds(); Rect c = content(); Desktop.damage(new Rect(c.x(), c.y() + 235, c.w(), 30)); } }
}
