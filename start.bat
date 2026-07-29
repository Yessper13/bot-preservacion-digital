@echo off
rem ==============================================================
rem  Bot de Barrido de Preservacion Digital - arranque Windows
rem  (doc parrafo 13). Compila el jar con el Maven Wrapper
rem  (mvnw.cmd - no necesita Maven instalado, solo JDK 17) y abre
rem  el frontend. Util para un clon nuevo del repositorio:
rem  bot-preservacion.jar no se versiona (ver .gitignore), asi que
rem  se genera aqui. La primera vez, mvnw.cmd descarga Maven solo
rem  (requiere internet una unica vez; luego queda cacheado).
rem  Todas las rutas usan %~dp0 explicito (no nombres "pelados")
rem  para que funcione sin importar desde donde se invoque.
rem ==============================================================
setlocal
set "APPDIR=%~dp0"
cd /d "%APPDIR%"

rem Si hay un JDK 17 en una ruta de instalacion comun, se antepone al PATH:
rem evita compilar con un JDK mas viejo que JAVA_HOME/PATH tengan por defecto
rem en esta maquina (ej. por otro proyecto). No hace nada si no encuentra uno;
rem en ese caso se usa el "java" que ya estuviera activo.
for /d %%D in (
    "C:\Program Files\Java\jdk-17*"
    "C:\Program Files\Eclipse Adoptium\jdk-17*"
    "C:\Program Files\Microsoft\jdk-17*"
    "C:\Program Files\Amazon Corretto\jdk17*"
) do (
    if exist "%%~D\bin\java.exe" (
        set "JAVA_HOME=%%~D"
        set "PATH=%%~D\bin;%PATH%"
    )
)

where java >nul 2>nul
if errorlevel 1 (
    echo [ERROR] No se encontro "java" en el PATH. Instale el JDK 17.
    pause
    exit /b 1
)

echo Compilando el proyecto ^(mvnw.cmd clean package^)...
cmd /c ""%APPDIR%mvnw.cmd" -q clean package -DskipTests"
if errorlevel 1 (
    echo [ERROR] La compilacion fallo. Revise los mensajes de Maven arriba.
    pause
    exit /b 1
)
copy /Y "%APPDIR%target\bot-preservacion.jar" "%APPDIR%bot-preservacion.jar" >nul

rem Usar JRE embebido si existe; si no, el java del sistema
set "JAVA_CMD=java"
if exist "%APPDIR%jre\bin\java.exe" set "JAVA_CMD=%APPDIR%jre\bin\java.exe"

start "Bot Preservacion" "%JAVA_CMD%" -jar "%APPDIR%bot-preservacion.jar"

rem Esperar a que el servicio responda y abrir el navegador
timeout /t 8 /nobreak >nul
start http://localhost:8025
