/* The bits of the C library the kernel needs. There is no libc here. */
#include "common.h"

void *memcpy(void *d, const void *s, u32 n) {
    void *r = d; u32 w = n >> 2; n &= 3;
    __asm__ volatile("rep movsl; movl %3,%%ecx; rep movsb" : "+D"(d), "+S"(s), "+c"(w) : "r"(n) : "memory");
    return r;
}
void *memset(void *d, int c, u32 n) {
    void *r = d; u32 w = n >> 2, v = (u8)c * 0x01010101u; n &= 3;
    __asm__ volatile("rep stosl; movl %3,%%ecx; rep stosb" : "+D"(d), "+c"(w) : "a"(v), "r"(n) : "memory");
    return r;
}
void *memmove(void *d, const void *s, u32 n) {
    if ((u32)d <= (u32)s || (u32)d >= (u32)s + n) return memcpy(d, s, n);
    u8 *a = d; const u8 *b = s;
    while (n--) a[n] = b[n];
    return d;
}
int memcmp(const void *a, const void *b, u32 n) {
    const u8 *x = a, *y = b;
    for (; n--; x++, y++) if (*x != *y) return *x - *y;
    return 0;
}
u32 strlen(const char *s) { u32 n = 0; while (s[n]) n++; return n; }
int strcmp(const char *a, const char *b) { while (*a && *a == *b) a++, b++; return (u8)*a - (u8)*b; }
int strncmp(const char *a, const char *b, u32 n) {
    for (; n--; a++, b++) { if (*a != *b) return (u8)*a - (u8)*b; if (!*a) break; }
    return 0;
}
void strlcpy(char *d, const char *s, u32 cap) {
    u32 i = 0;
    for (; i + 1 < cap && s[i]; i++) d[i] = s[i];
    d[i] = 0;
}
int atoi(const char *s) {
    int neg = *s == '-'; u32 v = 0;
    if (neg) s++;
    while (*s >= '0' && *s <= '9') v = v * 10 + (*s++ - '0');
    return neg ? -(int)v : (int)v;
}

/* Supports %d %u %x %s %c %% with '-', '0' and a width. */
int kvsnprintf(char *buf, u32 cap, const char *f, va_list ap) {
    u32 n = 0;
    #define PUT(ch) do { if (n + 1 < cap) buf[n] = (ch); n++; } while (0)
    for (; *f; f++) {
        if (*f != '%') { PUT(*f); continue; }
        int left = 0, width = 0; char pad = ' ', tmp[12]; const char *s = tmp; u32 len = 0;
        for (f++; *f == '-' || *f == '0'; f++) { if (*f == '-') left = 1; else pad = '0'; }
        while (*f >= '0' && *f <= '9') width = width * 10 + *f++ - '0';
        if (*f == 's') { s = va_arg(ap, const char *); if (!s) s = "(null)"; len = strlen(s); }
        else if (*f == 'c') { tmp[0] = (char)va_arg(ap, int); len = 1; }
        else if (*f == '%') { tmp[0] = '%'; len = 1; }
        else if (*f == 'd' || *f == 'u' || *f == 'x') {
            u32 v = va_arg(ap, u32), base = *f == 'x' ? 16 : 10; int neg = *f == 'd' && (int)v < 0;
            char *p = tmp + 12;
            if (neg) v = -v;
            do *--p = "0123456789abcdef"[v % base]; while (v /= base);
            if (neg) *--p = '-';
            s = p; len = tmp + 12 - p;
        } else break;
        int fill = width - (int)len;
        if (!left) while (fill-- > 0) PUT(pad);
        for (u32 i = 0; i < len; i++) PUT(s[i]);
        if (left) while (fill-- > 0) PUT(' ');
    }
    if (cap) buf[MIN(n, cap - 1)] = 0;
    return MIN(n, cap ? cap - 1 : 0);
}
int ksnprintf(char *buf, u32 cap, const char *fmt, ...) {
    va_list ap; va_start(ap, fmt); int n = kvsnprintf(buf, cap, fmt, ap); va_end(ap); return n;
}
void klog(const char *fmt, ...) {
    char b[256]; va_list ap; va_start(ap, fmt); kvsnprintf(b, sizeof b, fmt, ap); va_end(ap);
    for (char *p = b; *p; p++) serial_putc(*p);
    serial_putc('\n');
}
