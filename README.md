# NEURIX

A 32-bit x86 operating system written in Java. It boots from its own ISO into a
graphical desktop with a command shell. There is no Linux underneath, and no JVM.

**[Run it live in your browser](https://nithin205.github.io/NEURIX/)**

![Desktop](docs/desktop.png)

## How can an OS be written in Java?

A PC cannot run Java directly, so NEURIX brings its own compiler. `tools/Aot.java`
reads the class files that `javac` produces and translates every method that can
run into C, which gcc turns into a normal kernel.

    Java source  ->  javac  ->  class files  ->  Aot.java  ->  C  ->  gcc  ->  bootable kernel

Java's rules still hold. Objects are garbage collected, and a null reference, a bad
array index or a division by zero throws a real exception. Type `oops` in the
shell to see one caught.

Not everything can be Java. `boot/` holds a small layer in assembly and C that
enters the kernel, saves registers on interrupts and reads hardware ports. The
kernel, drivers, garbage collector, desktop, shell and apps are Java.

## What is inside

- **Kernel**: interrupts, paging, preemptive threads with CPU accounting, and a
  mark-and-sweep garbage collector
- **Drivers**: PS/2 keyboard and wheel mouse, timer, clock, serial port, PCI
- **Desktop**: windows you can move, resize, minimize and maximize, soft shadows,
  antialiased text, a taskbar and a launcher
- **Shell**: 32 commands, line editing, history, tab completion, scrollback, Ctrl+C
- **Apps**: Terminal, System Monitor, Settings, About

## Run it

**QEMU** (Windows, macOS, Linux):

    qemu-system-i386 -m 128 -rtc base=localtime -cdrom NEURIX.iso

Click the window to capture the mouse; Ctrl+Alt+G (Control+Option+G on a Mac) releases it.
A ready-made image is in `docs/os/os.iso`.

**VirtualBox** (not tested yet): create a VM of type *Other/Unknown (32-bit)* with
128 MB of memory, attach the ISO, leave EFI off, and set the pointing device to
*PS/2 Mouse*.

## Things to try

    info                    system summary
    oops                    use a null reference and watch Java catch it
    spawn                   hog the CPU, then watch System Monitor
    ps, then kill <id>      stop it again
    mem, gc                 look at the Java heap, then collect garbage
    crash                   the crash screen

| Shortcut | Action |
|---|---|
| Super, or Ctrl+Space | Open the launcher |
| Alt+Tab, or Ctrl+Tab | Next window |
| Alt+F4 | Close window |
| Page Up / Page Down, wheel | Scroll the terminal |

## Build it

On Ubuntu or Debian (or WSL on Windows):

    sudo apt install openjdk-21-jdk libasm-java gcc gcc-multilib make nasm grub-pc-bin grub-common xorriso mtools qemu-system-x86
    make run

To rename the OS, edit `src/neurix/Config.java`.

## Source map

| Where | Job |
|---|---|
| `src/neurix/Kernel.java` | Boot sequence |
| `src/neurix/hw` | Interrupts, paging and drivers |
| `src/neurix/kernel` | Threads, scheduler, crash screen |
| `src/neurix/vm` | Heap, garbage collector, runtime support |
| `src/neurix/ui` | Renderer, window manager, wallpapers |
| `src/neurix/apps` | Terminal, shell and the other apps |
| `src/neurix/fs` | In-memory file system |
| `jre` | A small Java class library: String, ArrayList and so on |
| `tools/Aot.java` | The Java-to-native compiler |
| `tools/Bake.java` | Draws the fonts and icons |
| `boot` | The assembly and C layer |

## Known limits

- Files live in memory and are lost at power off; there is no disk driver yet.
- Everything runs in kernel mode, on one CPU core. There are no user programs yet.
- The compiler does not support floating point, reflection or `synchronized`.
- No networking, sound or USB. BIOS boot only.
- Tested in QEMU and in the browser, not on real hardware.

## Credits

Boots with GNU GRUB. The compiler reads class files with the ASM library. Text uses
Inter (SIL Open Font License) and DejaVu Sans Mono. The live page in `docs/` runs the
OS in the v86 emulator (BSD licence) with the SeaBIOS firmware (LGPL).
