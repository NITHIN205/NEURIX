/* Boot sequence. */
#include "wm.h"
#include "fs.h"
extern u8 kernel_end[];

static void vga_die(const char *s) {                   /* no framebuffer: fall back to text mode */
    volatile u16 *v = (u16 *)0xb8000;
    for (int i = 0; i < 2000; i++) v[i] = 0x0720;
    while (*s) *v++ = 0x0f00 | (u8)*s++;
    for (;;) __asm__ volatile("cli; hlt");
}
void kmain(u32 magic, u8 *mb) {
    if (magic != 0x2badb002) vga_die("Please start this kernel with a Multiboot loader such as GRUB.");
    u32 flags = *(u32 *)mb; ram_kb = *(u32 *)(mb + 8);
    int bpp = mb[108], type = mb[109]; u32 fb = *(u32 *)(mb + 88), pitch = *(u32 *)(mb + 96);
    int w = *(int *)(mb + 100), h = *(int *)(mb + 104);
    if (!(flags & (1 << 12)) || type != 1 || (bpp != 32 && bpp != 24)) vga_die("This OS needs a 24- or 32-bit graphics mode.");
    if (ram_kb < 24 * 1024) vga_die("This OS needs at least 32 MB of memory.");
    cpu_init();
    heap_init((u32)kernel_end, 0x100000 + ram_kb * 1024);
    drivers_init();
    klog(OS_NAME " " OS_VERSION ": %d MB RAM, %dx%dx%d at %x", ram_kb / 1024, w, h, bpp, fb);
    gfx_init(fb, pitch, w, h, bpp);

    rect all = { 0, 0, w, h };                         /* splash while the wallpaper renders */
    gfx_fill(0, 0, w, h, 0x141925);
    gfx_icon((w - 96) / 2, h / 2 - 80, &ico_logo);
    gfx_text(&font_title, (w - gfx_text_w(&font_title, OS_NAME)) / 2, h / 2 + 34, OS_NAME, C_TEXT);
    gfx_flush(all);

    fs_init();
    sched_init();
    event_thread = thread_new("desktop", wm_run, NULL, 1);
    klog("boot: done, starting threads");
    for (;;) __asm__ volatile("sti; hlt");             /* this context is now the idle thread */
}
