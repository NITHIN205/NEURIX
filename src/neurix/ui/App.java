package neurix.ui;

import neurix.apps.*;

/** The installed apps, in menu order. */
public final class App {
    public final String command, name, about; public final Icon icon, small; private final Runnable launch;
    private App(String command, String name, String about, Icon icon, Icon small, Runnable launch) { this.command = command; this.name = name; this.about = about; this.icon = icon; this.small = small; this.launch = launch; }

    public static final App TERMINAL = new App("terminal", "Terminal", "Command shell", Icon.TERMINAL, Icon.TERMINAL_SMALL, () -> Desktop.show(new Terminal()));
    public static final App MONITOR = new App("monitor", "System Monitor", "CPU, memory and threads", Icon.MONITOR, Icon.MONITOR_SMALL, () -> { if (!Desktop.focus(App.MONITOR)) Desktop.show(new SystemMonitor()); });
    public static final App SETTINGS = new App("settings", "Settings", "Wallpaper, colour and clock", Icon.SETTINGS, Icon.SETTINGS_SMALL, () -> { if (!Desktop.focus(App.SETTINGS)) Desktop.show(new Settings()); });
    public static final App ABOUT = new App("about", "About", "This computer", Icon.ABOUT, Icon.ABOUT_SMALL, () -> { if (!Desktop.focus(App.ABOUT)) Desktop.show(new About()); });
    public static final App[] ALL = { TERMINAL, MONITOR, SETTINGS, ABOUT };

    public void open() { launch.run(); }
}
