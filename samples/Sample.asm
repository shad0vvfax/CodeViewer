; NASM x86-64 sample for VB Viewer
; Build:  nasm -f elf64 Sample.asm && ld -o hello Sample.o

BITS 64
DEFAULT REL

%define SYS_WRITE 1
%define SYS_EXIT  60
%define STDOUT    1

section .data
    msg:      db "Hello, World!", 10
    msg_len   equ $ - msg
    banner:   db "== VB Viewer asm sample ==", 10
    banner_len equ $ - banner

section .bss
    scratch:  resb 64

section .text
    global _start

; --- utility macros ------------------------------------------------------
%macro SYSCALL3 4
    mov rax, %1
    mov rdi, %2
    mov rsi, %3
    mov rdx, %4
    syscall
%endmacro

; --- entry point ---------------------------------------------------------
_start:
    SYSCALL3 SYS_WRITE, STDOUT, banner, banner_len
    call print_hello
    mov rax, SYS_EXIT
    xor rdi, rdi
    syscall

print_hello:
    SYSCALL3 SYS_WRITE, STDOUT, msg, msg_len
    ret

; --- data-only helper section --------------------------------------------
struc point
    .x: resq 1
    .y: resq 1
endstruc
