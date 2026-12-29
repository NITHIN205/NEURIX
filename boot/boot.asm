; Entry point. GRUB loads us in 32-bit protected mode with a linear framebuffer.
; Everything after this small layer is Java, compiled ahead of time.
bits 32
FLAGS equ 1 | 2 | 4                     ; page-align modules, memory info, video mode
MAGIC equ 0x1BADB002

section .multiboot
align 4
    dd MAGIC, FLAGS, -(MAGIC + FLAGS)
    dd 0, 0, 0, 0, 0                    ; address fields, unused for ELF
    dd 0, 1024, 768, 32                 ; linear graphics mode we would like

section .bss
align 16
global stack_top
    resb 65536
stack_top:

section .text
global _start, gdt_load
extern kmain, interrupt, exc
_start:
    cli
    mov esp, stack_top
    push ebx                            ; multiboot info
    push eax                            ; multiboot magic
    call kmain                          ; neurix.Kernel.main
.hang:
    hlt
    jmp .hang

gdt_load:                               ; void gdt_load(int gdtr)
    mov eax, [esp + 4]
    lgdt [eax]
    mov ax, 0x10
    mov ds, ax
    mov es, ax
    mov fs, ax
    mov gs, ax
    mov ss, ax
    jmp 0x08:.done
.done:
    ret

; One small stub per vector: push a dummy error code when the CPU does not
; supply one, then the vector number, then join the common path.
%macro STUB 1
stub%1:
  %if !(%1 = 8 || (%1 >= 10 && %1 <= 14) || %1 = 17 || %1 = 21)
    push dword 0
  %endif
    push dword %1
    jmp isr_common
%endmacro
%assign i 0
%rep 49
    STUB i
  %assign i i+1
%endrep

; Saves the registers and the thread's in-flight Java exception, then calls
; neurix.hw.Interrupts.dispatch(esp). The value it returns is the stack to
; resume on: returning a different one is how threads switch.
isr_common:
    pushad
    push ds
    push es
    push fs
    push gs
    mov ax, 0x10
    mov ds, ax
    mov es, ax
    cld
    push dword [exc]
    mov dword [exc], 0
    push esp
    call interrupt
    mov esp, eax
    pop dword [exc]
    pop gs
    pop fs
    pop es
    pop ds
    popad
    add esp, 8
    iretd

section .rodata
global stub_table, assets
stub_table:
%assign i 0
%rep 49
    dd stub%+i
  %assign i i+1
%endrep
align 4
assets:
    incbin "build/assets.bin"           ; fonts and icons, made by tools/Bake.java

section .note.GNU-stack noalloc noexec nowrite progbits
