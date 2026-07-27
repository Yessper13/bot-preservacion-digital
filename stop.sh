#!/bin/bash
# ══════════════════════════════════════════════════════════
#  Bot de Barrido de Preservacion Digital — detener Linux
#  Si esta instalado como servicio systemd lo detiene con systemctl;
#  si fue arrancado manualmente con start.sh, mata el proceso por PID.
# ══════════════════════════════════════════════════════════
cd "$(dirname "$0")"

if systemctl is-enabled --quiet bot-preservacion 2>/dev/null; then
  echo "Deteniendo servicio systemd bot-preservacion..."
  sudo systemctl stop bot-preservacion
  exit 0
fi

if [ -f bot.pid ] && kill -0 "$(cat bot.pid)" 2>/dev/null; then
  PID="$(cat bot.pid)"
  echo "Deteniendo proceso manual (PID $PID)..."
  kill "$PID"
  rm -f bot.pid
  exit 0
fi

PID="$(pgrep -f "java .*-jar .*bot-preservacion\.jar" | head -1)"
if [ -z "$PID" ]; then
  echo "El bot no esta corriendo."
  exit 0
fi

echo "Deteniendo proceso manual (PID $PID)..."
kill "$PID"
rm -f bot.pid
