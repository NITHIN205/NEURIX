package neurix.apps;

import java.util.ArrayList;
import neurix.Config;
import neurix.fs.*;
import neurix.hw.*;
import neurix.kernel.*;
import neurix.ui.*;
import neurix.vm.Heap;

/** The command shell. Each terminal runs one in its own thread. */
final class Shell implements Runnable {
    interface Action { void run(String[] args); }
    /** Quick commands hold the scheduler lock, so two shells never change the files at the same time. */
    private record Command(String name, String usage, String help, boolean quick, Action action) {}

    private final Terminal out; private Node dir;
    private final ArrayList<Command> commands = new ArrayList<>(); private final ArrayList<String> history = new ArrayList<>();

    Shell(Terminal out) {
        this.out = out;
        quick("help", "[command]", "Show this list", this::help);
        quick("ls", "[path]", "List a directory", this::list);
        quick("tree", "[path]", "List everything below a directory", a -> tree(FileSystem.getDirectory(dir, arg(a, 1, ".")), 0));
        quick("cd", "[path]", "Change directory", a -> dir = FileSystem.getDirectory(dir, arg(a, 1, "/home")));
        quick("pwd", "", "Print the current directory", a -> say(dir.path()));
        quick("cat", "<file>", "Show a file", a -> { need(a, 1); for (int i = 1; i < a.length; i++) show(FileSystem.getFile(dir, a[i]).read()); });
        quick("echo", "<text> [> file]", "Print text, or save it (>> appends)", this::echo);
        quick("touch", "<file>", "Create an empty file", a -> { need(a, 1); for (int i = 1; i < a.length; i++) if (FileSystem.find(dir, a[i]) == null) FileSystem.create(dir, a[i], false); });
        quick("mkdir", "<name>", "Create a directory", a -> { need(a, 1); for (int i = 1; i < a.length; i++) FileSystem.create(dir, a[i], true); });
        quick("cp", "<from> <to>", "Copy a file", a -> { need(a, 2); FileSystem.copy(dir, a[1], a[2], false); });
        quick("mv", "<from> <to>", "Move or rename a file", a -> { need(a, 2); FileSystem.copy(dir, a[1], a[2], true); });
        quick("rm", "[-r] <name>", "Remove a file or directory", this::remove);
        quick("ps", "", "List threads", this::threads);
        quick("spawn", "", "Start a thread that keeps the CPU busy", a -> { Task t = Scheduler.start("busy", () -> { while (true); }, false); say("Started thread " + t.id + ". It uses all the CPU it can get; stop it with 'kill " + t.id + "'."); });
        slow("kill", "<id>", "Stop a thread", this::kill);
        quick("mem", "", "Memory use", a -> say("Used " + (Heap.used >> 10) + " KB of " + (Heap.total >> 10) + " KB heap, " + Heap.collections + " garbage collections so far"));
        slow("gc", "", "Collect garbage now", a -> say("Freed " + (Heap.collectNow() >> 10) + " KB; " + (Heap.used >> 10) + " KB still in use"));
        quick("uptime", "", "Time since boot", a -> say("up " + Text.duration(Clock.seconds()) + ", CPU " + (Scheduler.load + 5) / 10 + "%"));
        quick("date", "", "Date and time", a -> { Clock.Time t = Clock.now(); say(t.year() + "-" + Text.two(t.month()) + "-" + Text.two(t.day()) + " " + Text.two(t.hour()) + ":" + Text.two(t.min()) + ":" + Text.two(t.sec())); });
        slow("lspci", "", "List hardware on the PCI bus", this::devices);
        quick("info", "", "System summary", this::info);
        quick("open", "<app>", "Open an app window", this::open);
        quick("calc", "<expression>", "Integer calculator", a -> { need(a, 1); say("" + Calculator.evaluate(join(a, 1, a.length))); });
        slow("primes", "[limit]", "Count primes (Ctrl+C stops it)", this::primes);
        slow("sleep", "[seconds]", "Wait", a -> { int end = Clock.seconds() + Integer.parseInt(arg(a, 1, "1")); while (!out.interrupted && Clock.seconds() < end) Scheduler.sleep(50); });
        quick("history", "", "Commands you typed", a -> { for (int i = 0; i < history.size(); i++) say(Text.right("" + (i + 1), 4) + "  " + history.get(i)); });
        quick("clear", "", "Clear the screen (Ctrl+L)", a -> out.clear());
        quick("oops", "", "Use a null reference, to see Java catch it", a -> { String s = null; say("" + s.length()); });
        slow("crash", "", "Write to forbidden memory, to see the crash screen", a -> Native.poke(0, 1));
        slow("exit", "", "Close this terminal", a -> Scheduler.exit());
        slow("reboot", "", "Restart", a -> Machine.reboot());
        slow("shutdown", "", "Turn off", a -> { Machine.powerOff(); say("This machine has no power control that " + Config.NAME + " knows. You can turn it off now."); });
    }
    private void quick(String name, String usage, String help, Action a) { commands.add(new Command(name, usage, help, true, a)); }
    private void slow(String name, String usage, String help, Action a) { commands.add(new Command(name, usage, help, false, a)); }

    // ---- helpers for commands ----
    private void say(String s) { out.print(s); out.print("\n"); }
    private void show(String s) { out.print(s); if (!s.isEmpty() && !s.endsWith("\n")) out.print("\n"); }
    private static String arg(String[] a, int i, String otherwise) { return i < a.length ? a[i] : otherwise; }
    private void need(String[] a, int n) { if (a.length <= n) throw new ShellException("usage: " + a[0] + " " + command(a[0]).usage); }
    private Command command(String name) { for (Command c : commands) if (c.name.equals(name)) return c; return null; }
    private static String join(String[] a, int from, int to) { StringBuilder b = new StringBuilder(); for (int i = from; i < to; i++) { if (i > from) b.append(' '); b.append(a[i]); } return b.toString(); }

    // ---- commands ----
    private void help(String[] a) {
        for (Command c : commands) if (a.length < 2 || c.name.equals(a[1])) { out.print("  " + Text.left(c.name + " " + c.usage, 22), Terminal.YELLOW); say(c.help); }
    }
    private void list(String[] a) {
        Node d = FileSystem.get(dir, arg(a, 1, "."));
        if (!d.directory) { say(Text.right("" + d.size(), 8) + "  " + d.name); return; }
        for (Node n : d.children()) if (n.directory) { out.print("       -  "); out.print(n.name + "/\n", Terminal.BLUE); } else say(Text.right("" + n.size(), 8) + "  " + n.name);
    }
    private void tree(Node d, int depth) {
        for (Node n : d.children()) {
            for (int i = 0; i < depth; i++) out.print("|  ", Terminal.GREY);
            out.print(n.name + (n.directory ? "/\n" : "\n"), n.directory ? Terminal.BLUE : Terminal.WHITE);
            if (n.directory && depth < 24) tree(n, depth + 1);
        }
    }
    private void echo(String[] a) {
        int mark = a.length;
        for (int i = a.length - 1; i > 0; i--) if (a[i].equals(">") || a[i].equals(">>")) mark = i;
        String s = join(a, 1, mark) + "\n";
        if (mark == a.length) { out.print(s); return; }
        if (mark != a.length - 2) throw new ShellException("usage: echo <text> > <file>");
        FileSystem.open(dir, a[mark + 1]).write(s, a[mark].equals(">>"));
    }
    private void remove(String[] a) {
        boolean all = arg(a, 1, "").equals("-r"); int from = all ? 2 : 1;
        need(a, from);
        for (int i = from; i < a.length; i++) FileSystem.remove(FileSystem.get(dir, a[i]), all);
    }
    private void threads(String[] a) {
        out.print("  ID     CPU  STATE    NAME\n", Terminal.DIM);
        for (Task t : Scheduler.tasks) if (t != null) say(Text.right("" + t.id, 4) + Text.right(Text.percent(t.permille), 8) + "  " + (t.isRunning() ? "running  " : "waiting  ") + t.name);
    }
    private void kill(String[] a) {
        need(a, 1); Task t = Scheduler.find(Integer.parseInt(a[1]));
        if (t == null) throw new ShellException(a[1] + ": no such thread");
        if (t.system) throw new ShellException(a[1] + ": system threads cannot be stopped");
        Scheduler.kill(t);
    }
    private static final String[] DEVICES = { "Legacy", "Storage", "Network", "Display", "Multimedia", "Memory", "Bridge", "Communication", "System", "Input", "Dock", "Processor", "Serial bus" };
    private void devices(String[] a) {
        for (int b = 0; b < 256 && !out.interrupted; b++) for (int d = 0; d < 32; d++) for (int f = 0; f < 8; f++) {
            int id = Machine.pci(b, d, f, 0);
            if ((id & 0xffff) == 0xffff) { if (f == 0) break; continue; }
            int kind = Machine.pci(b, d, f, 8) >>> 24;
            say(Text.hex(b, 2) + ":" + Text.hex(d, 2) + "." + f + "  " + Text.hex(id & 0xffff, 4) + ":" + Text.hex(id >>> 16, 4) + "  " + (kind < DEVICES.length ? DEVICES[kind] : "Other"));
            if (f == 0 && (Machine.pci(b, d, 0, 12) & 0x800000) == 0) break;
        }
    }
    private static final String[] STAR = { "       .       ", "      / \\      ", "     /   \\     ", " .--'     '--. ", " '--.     .--' ", "     \\   /     ", "      \\ /      ", "       '       " };
    private void info(String[] a) {
        String[] label = { "", "", "CPU", "Memory", "Display", "Uptime", "Written in", "" };
        String[] value = { "", "", Machine.cpuName(), (Heap.used >> 20) + " of " + (Heap.total >> 20) + " MB used", Graphics.screen.width + "x" + Graphics.screen.height, Text.duration(Clock.seconds()), "Java", "" };
        for (int i = 0; i < STAR.length; i++) {
            out.print(STAR[i] + "  ", Terminal.YELLOW);
            if (i == 1) { out.print(Config.NAME, Terminal.GOLD); out.print(" " + Config.VERSION); }
            out.print(Text.left(label[i], label[i].isEmpty() ? 0 : 12), Terminal.CYAN); say(value[i]);
        }
    }
    private void open(String[] a) {
        for (App p : App.ALL) if (p.command.equals(arg(a, 1, ""))) { Desktop.request(p); return; }
        throw new ShellException("usage: open terminal | monitor | settings | about");
    }
    private void primes(String[] a) {
        int limit = Integer.parseInt(arg(a, 1, "200000")), found = 0, last = 0, start = Clock.millis();
        for (int i = 2; i <= limit && !out.interrupted; i++) {
            boolean prime = true;
            for (int k = 2; k <= i / k; k++) if (i % k == 0) { prime = false; break; }
            if (prime) { found++; last = i; }
        }
        if (!out.interrupted) say(found + " primes up to " + limit + ", largest " + last + " (" + (Clock.millis() - start) + " ms)");
    }

    // ---- line editor ----
    private int startLine, startCol;
    private void prompt() {
        dir = dir.surviving();
        out.print(Config.HOST, Terminal.CYAN); out.print(" " + dir.path(), Terminal.BLUE); out.print(" > ", Terminal.YELLOW);
        startLine = out.line; startCol = out.col;
    }
    private String readLine() {
        StringBuilder b = new StringBuilder(); int cur = 0, past = history.size();
        prompt();
        while (true) {
            int k = out.readKey();
            if (k == '\n') { place(b.length()); out.print("\n"); return b.toString(); }
            if (k == 3) { out.print("^C\n", Terminal.DIM); return ""; }
            if (k == 12) { out.clear(); prompt(); }
            else if (k == '\t') { String add = complete(b.toString().substring(0, cur)); b.insert(cur, add); cur += add.length(); }
            else if (k == '\b') { if (cur > 0) { b.delete(cur - 1, cur); cur--; } }
            else if (k == Input.DELETE) { if (cur < b.length()) b.delete(cur, cur + 1); }
            else if (k == Input.LEFT) cur = Math.max(0, cur - 1);
            else if (k == Input.RIGHT) cur = Math.min(b.length(), cur + 1);
            else if (k == Input.HOME) cur = 0;
            else if (k == Input.END || k == 5) cur = b.length();
            else if (k == 21) { b.delete(0, cur); cur = 0; }
            else if (k == Input.UP || k == Input.DOWN) {
                int p = past + (k == Input.UP ? -1 : 1);
                if (p < 0 || p > history.size()) continue;
                past = p; b = new StringBuilder(p == history.size() ? "" : history.get(p)); cur = b.length();
            }
            else if (k >= 32 && k < 127) { if (b.length() < 255) { b.insert(cur, "" + (char) k); cur++; } }
            else continue;
            Scheduler.lock();                                            // repaint the line in one step
            try { out.moveTo(startLine, startCol); out.eraseBelow(); out.print(b.toString()); place(cur); } finally { Scheduler.unlock(); }
        }
    }
    private void place(int index) {
        int p = startCol + index, l = startLine + p / out.cols, c = p % out.cols;
        if (l > out.last) { l = out.last; c = out.cols; }
        out.moveTo(l, c); Desktop.wake();
    }
    /** Returns the text to add to the word being typed, or lists the choices when there are several. */
    private String complete(String typed) {
        String word = typed.substring(typed.lastIndexOf(' ') + 1), leaf = word.substring(word.lastIndexOf('/') + 1), best = null;
        ArrayList<String> hits = new ArrayList<>();
        if (typed.trim().equals(word)) { for (Command c : commands) if (c.name.startsWith(leaf)) hits.add(c.name); }
        else {
            Node d = FileSystem.find(dir, word.substring(0, word.length() - leaf.length()));
            if (d != null && d.directory) for (Node n : d.children()) if (n.name.startsWith(leaf)) hits.add(n.directory ? n.name + "/" : n.name);
        }
        if (hits.isEmpty()) return "";
        for (String h : hits) {
            if (best == null) best = h;
            int i = 0; while (i < best.length() && i < h.length() && best.charAt(i) == h.charAt(i)) i++;
            best = best.substring(0, i);
        }
        if (hits.size() == 1) return best.substring(leaf.length()) + (best.endsWith("/") ? "" : " ");
        if (best.length() == leaf.length()) { out.moveTo(out.last, 0); out.print("\n"); for (String h : hits) out.print(h + "  "); out.print("\n"); prompt(); }
        return best.substring(leaf.length());
    }
    /** Spaces separate words; double quotes group them. */
    private static String[] split(String s) {
        ArrayList<String> words = new ArrayList<>(); StringBuilder w = new StringBuilder(); boolean quoted = false, any = false;
        for (int i = 0; i <= s.length(); i++) {
            char c = i < s.length() ? s.charAt(i) : ' ';
            if (i == s.length() || c == ' ' && !quoted) { if (any) words.add(w.toString()); w = new StringBuilder(); any = false; }
            else { any = true; if (c == '"') quoted = !quoted; else w.append(c); }
        }
        String[] a = new String[words.size()];
        for (int i = 0; i < a.length; i++) a[i] = words.get(i);
        return a;
    }
    private void execute(String[] a) {
        Command c = command(a[0]);
        if (c == null) { out.print(a[0] + ": command not found.", Terminal.RED); out.print(" Type "); out.print("help", Terminal.YELLOW); say(" for the list."); return; }
        try {
            if (c.quick) Scheduler.lock();
            try { c.action.run(a); } finally { if (c.quick) Scheduler.unlock(); }
        }
        catch (ShellException | FileException e) { out.print(a[0] + ": " + e.getMessage() + "\n", Terminal.RED); }
        catch (NumberFormatException | ArithmeticException e) { out.print(a[0] + ": " + e.getMessage() + "\n", Terminal.RED); }
        catch (Throwable e) { out.print("Caught " + e + "\n", Terminal.RED); say("Only this command failed. The shell and the rest of the system keep running."); }
    }
    public void run() {
        dir = FileSystem.find(null, "/home"); if (dir == null) dir = FileSystem.find(null, "/");
        out.print(Config.NAME, Terminal.GOLD); out.print(" " + Config.VERSION + "   Type "); out.print("help", Terminal.YELLOW); say(" to see what you can do.\n");
        while (true) {
            String s = readLine(); String[] a = split(s);
            out.interrupted = false;
            if (a.length == 0) continue;
            if (history.isEmpty() || !history.get(history.size() - 1).equals(s)) history.add(s);
            if (history.size() > 50) history.remove(0);
            out.busy = true; execute(a); out.busy = false;
            if (out.interrupted) out.print("^C\n", Terminal.DIM);
            out.interrupted = false;
        }
    }
}
