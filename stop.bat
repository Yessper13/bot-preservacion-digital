@echo off
rem ══════════════════════════════════════════════════════════
rem  Bot de Barrido de Preservacion Digital — detener Windows
rem  Cierra la ventana de consola "Bot Preservacion" abierta por start.bat.
rem ══════════════════════════════════════════════════════════
taskkill /FI "WINDOWTITLE eq Bot Preservacion*" /T /F >nul 2>&1
if errorlevel 1 (
    echo El bot no estaba corriendo, o no se pudo detener.
) else (
    echo Bot detenido.
)
pause
