# Targets: make (build the ISO), make run (start it in QEMU), make fonts, make clean
ASM  := /usr/share/java/asm.jar:/usr/share/java/asm-tree.jar:/usr/share/java/asm-analysis.jar
JC   := javac -nowarn -Xlint:none -XDstringConcat=inline -g:none
ISO  := NEURIX.iso
B    := build

$(ISO): $(B)/kernel.elf iso/grub.cfg
	mkdir -p $(B)/iso/boot/grub
	cp $(B)/kernel.elf $(B)/iso/boot/; cp iso/grub.cfg $(B)/iso/boot/grub/
	grub-mkrescue -o $@ $(B)/iso 2>/dev/null

# Java source -> class files -> one C file -> kernel
$(B)/kernel.c: $(shell find jre src -name '*.java') tools/Aot.java
	mkdir -p $(B)
	rm -rf $(B)/tools $(B)/jre $(B)/app
	javac -cp $(ASM) -d $(B)/tools tools/Aot.java
	$(JC) --patch-module java.base=jre:src -d $(B)/jre $(shell find jre -name '*.java')
	$(JC) --patch-module java.base=jre:src -d $(B)/app $(shell find src -name '*.java')
	java -cp $(ASM):$(B)/tools Aot $@ $(B)/app $(B)/jre
$(B)/kernel.o: $(B)/kernel.c boot/runtime.h
	gcc -m32 -march=i686 -std=gnu11 -O2 -w -ffreestanding -fwrapv -fno-strict-aliasing -fno-delete-null-pointer-checks -fno-pic -fno-pie \
	    -fno-stack-protector -fno-builtin -fno-asynchronous-unwind-tables -fno-omit-frame-pointer -mgeneral-regs-only -Iboot -c $< -o $@
$(B)/boot.o: boot/boot.asm assets/assets.bin
	mkdir -p $(B) && cp assets/assets.bin $(B)/ && nasm -f elf32 $< -o $@
$(B)/kernel.elf: $(B)/boot.o $(B)/kernel.o boot/link.ld
	gcc -m32 -nostdlib -static -no-pie -Wl,-T,boot/link.ld -Wl,--build-id=none -Wl,-z,noexecstack -o $@ $(B)/boot.o $(B)/kernel.o

run: $(ISO)
	qemu-system-i386 -m 128 -rtc base=localtime -cdrom $(ISO) -serial stdio
UI ?= Inter-Medium.otf
BOLD ?= Inter-SemiBold.otf
MONO ?= DejaVuSansMono.ttf
fonts:                                  # only needed after editing tools/Bake.java
	java -Djava.awt.headless=true tools/Bake.java assets/assets.bin $(UI) $(BOLD) $(MONO)
clean:
	rm -rf $(B) $(ISO)
.PHONY: run fonts clean
