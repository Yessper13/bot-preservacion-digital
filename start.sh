#!/bin/bash
# ══════════════════════════════════════════════════════════
#  Bot de Barrido de Preservacion Digital — arranque manual Linux
#  Uso normal en el servidor: systemctl start bot-preservacion
#  (ver instalar-servidor.sh, que instala el servicio la primera vez).
#  Este script sirve para pruebas manuales sin systemd.
# ══════════════════════════════════════════════════════════
cd "$(dirname "$0")"

# Compilar el jar con el Maven Wrapper (./mvnw — no necesita Maven instalado,
# solo JDK 17). Util para un clon nuevo del repositorio: bot-preservacion.jar
# no se versiona (.gitignore). La primera vez, mvnw descarga Maven solo
# (requiere internet una unica vez; luego queda cacheado en ~/.m2).
if ! command -v java >/dev/null 2>&1; then
  echo "ERROR: no se encontro 'java' en el PATH. Instale el JDK 17." >&2
  exit 1
fi
chmod +x ./mvnw 2>/dev/null
echo "Compilando el proyecto (./mvnw clean package)..."
if ! ./mvnw -q clean package -DskipTests; then
  echo "ERROR: la compilacion fallo. Revise los mensajes de Maven arriba." >&2
  exit 1
fi
cp -f target/bot-preservacion.jar bot-preservacion.jar

JAVA_CMD="$(command -v java)"
[ -x "jre/bin/java" ] && JAVA_CMD="jre/bin/java"

if [ -z "$JAVA_CMD" ]; then
  echo "ERROR: no se encontro 'java' en el PATH." >&2
  exit 1
fi

nohup "$JAVA_CMD" -jar bot-preservacion.jar > bot.log 2>&1 &
echo $! > bot.pid
echo "Bot iniciado, PID $!  (log: bot.log)"

echo "Esperando a que el servicio responda en :8025..."
for i in $(seq 1 30); do
  curl -s http://localhost:8025/api/estado >/dev/null 2>&1 && break
  sleep 1
done

IP="$(hostname -I 2>/dev/null | awk '{print $1}')"
echo "Abrir en el navegador: http://${IP:-<ip-del-servidor>}:8025"
