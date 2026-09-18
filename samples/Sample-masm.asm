; MASM 32-bit sample for VB Viewer
; Build:  ml /c /coff Sample-masm.asm && link /subsystem:console Sample-masm.obj

.386
.model flat, stdcall
option casemap:none

includelib kernel32.lib
includelib msvcrt.lib

ExitProcess PROTO STDCALL, :DWORD
printf      PROTO C, :DWORD, :VARARG

; --- data ---------------------------------------------------------------
.data
    msg     BYTE "Hello, World!", 10, 0
    fmt     BYTE "count = %d", 10, 0
    counter DWORD 0

.const
    LIMIT = 5

; --- code ---------------------------------------------------------------
.code

incr PROC
    mov  eax, counter
    inc  eax
    mov  counter, eax
    ret
incr ENDP

main PROC
    invoke printf, ADDR msg

    mov ecx, LIMIT
loop_top:
    call incr
    invoke printf, ADDR fmt, counter
    dec  ecx
    jnz  loop_top

    invoke ExitProcess, 0
    ret
main ENDP

END main
