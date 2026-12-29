# Targets: make (build the ISO), make run (start it in QEMU), make clean
CC      ?= gcc
CFLAGS  := -m32 -march=i686 -std=gnu11 -O2 -Wall -Wextra -ffreestanding -fno-pic -fno-pie \
           -fno-stack-protector -fno-builtin -fno-asynchronous-unwind-tables -mgeneral-regs-only
OBJ     := build/boot.o $(patsubst src/%.c,build/%.o,$(wildcard src/*.c))
ISO     := NovaOS.iso

$(ISO): build/kernel.elf iso/grub.cfg
	mkdir -p build/iso/boot/grub
	cp build/kernel.elf build/iso/boot/; cp iso/grub.cfg build/iso/boot/grub/
	grub-mkrescue -o $@ build/iso 2>/dev/null
build/kernel.elf: $(OBJ) src/link.ld
	$(CC) -m32 -nostdlib -static -no-pie -Wl,-T,src/link.ld -Wl,--build-id=none -o $@ $(OBJ)
build/%.o: src/%.c $(wildcard src/*.h) | build
	$(CC) $(CFLAGS) -c $< -o $@
build/boot.o: src/boot.asm | build
	nasm -f elf32 $< -o $@
build:
	mkdir -p build
run: $(ISO)
	qemu-system-i386 -m 128 -rtc base=localtime -cdrom $(ISO) -serial stdio
clean:
	rm -rf build $(ISO)
.PHONY: run clean
