package neurix;

import neurix.fs.FileSystem;
import neurix.hw.*;
import neurix.kernel.Scheduler;
import neurix.ui.*;
import neurix.vm.Heap;

/** Boot sequence. boot.asm calls main with what GRUB left in the registers. */
public final class Kernel {
    static void main(int magic, int info) {
        int flags = Native.peek(info), fb = Native.peek(info + 88), pitch = Native.peek(info + 96), w = Native.peek(info + 100), h = Native.peek(info + 104), bpp = Native.peek8(info + 108);
        Machine.ramKb = Native.peek(info + 8);
        Heap.init(Native.heapStart(), 0x100000 + Machine.ramKb * 1024);             // from here on, `new` works
        Scheduler.prepare();
        if (magic != 0x2badb002) die("Please start this kernel with a Multiboot loader such as GRUB.");
        if ((flags & 1 << 12) == 0 || Native.peek8(info + 109) != 1 || bpp != 32) die(Config.NAME + " needs a 32-bit graphics mode.");
        if (Machine.ramKb < 40 * 1024) die(Config.NAME + " needs at least 48 MB of memory.");
        Machine.init();
        Interrupts.init();
        Clock.init();
        Input.init();
        Machine.log(Config.NAME + " " + Config.VERSION + ": " + Machine.ramKb / 1024 + " MB RAM, " + w + "x" + h + "x" + bpp + " at " + Text.hex(fb, 8));

        Assets.load();
        Graphics g = Graphics.screen = new Graphics(fb, pitch, w, h);
        g.fill(0, 0, w, h, 0x141925);                                   // splash while the wallpaper renders
        g.icon((w - 96) / 2, h / 2 - 80, Icon.LOGO);
        g.text(Font.TITLE, (w - Font.TITLE.width(Config.NAME)) / 2, h / 2 + 34, Config.NAME, Theme.TEXT);
        g.flush(g.bounds());

        FileSystem.init();
        Scheduler.init();
        Input.listener = Scheduler.start("desktop", Desktop::run, true);
        Machine.log("boot: done, starting threads");
        while (true) Native.waitForInterrupt();                         // this is now the idle thread
    }
    /** No graphics: write to the text screen instead. */
    private static void die(String s) {
        for (int i = 0; i < 2000; i++) Native.poke16(0xb8000 + i * 2, 0x0720);
        for (int i = 0; i < s.length(); i++) Native.poke16(0xb8000 + i * 2, 0x0f00 | s.charAt(i));
        Native.irqSave();
        while (true);
    }
}
