@echo off
rem ══════════════════════════════════════════════════════════
rem  Bot de Barrido de Preservacion Digital — arranque Windows
rem  (doc §13). Abre el frontend en el navegador al iniciar.
rem ══════════════════════════════════════════════════════════
cd /d "%~dp0"

rem Usar JRE embebido si existe; si no, el java del sistema
set JAVA_CMD=java
if exist "jre\bin\java.exe" set JAVA_CMD=jre\bin\java.exe

start "Bot Preservacion" %JAVA_CMD% -jar bot-preservacion.jar

rem Esperar a que el servicio responda y abrir el navegador
timeout /t 8 /nobreak >nul
start http://localhost:8025
