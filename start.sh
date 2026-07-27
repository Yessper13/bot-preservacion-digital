#!/bin/bash
# ══════════════════════════════════════════════════════════
#  Bot de Barrido de Preservacion Digital — arranque manual Linux
#  Uso normal en el servidor: systemctl start bot-preservacion
#  (ver instalar-servidor.sh, que instala el servicio la primera vez).
#  Este script sirve para pruebas manuales sin systemd.
# ══════════════════════════════════════════════════════════
cd "$(dirname "$0")"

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
