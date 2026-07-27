#!/bin/bash
# ══════════════════════════════════════════════════════════
#  Bot de Barrido de Preservacion Digital — instalacion en servidor Linux
#
#  Ejecutar UNA VEZ, con sudo, despues de copiar esta carpeta completa
#  al servidor (ej. /opt/tomcat/bot-preservacion):
#
#      sudo ./instalar-servidor.sh
#
#  Que hace:
#   1. Reemplaza los conversores incluidos en conversores/linux/ por
#      symlinks a los que YA estan instalados y en uso por CRONOS
#      (LibreOffice, FFmpeg, veraPDF, Ghostscript), sin duplicar binarios.
#   2. Respalda config/bot-config.properties si viene de otra maquina
#      (las claves cifradas de esa carpeta no van a descifrar aqui), para
#      que el wizard del frontend arranque limpio.
#   3. Crea logs/ y checkpoint/.
#   4. Genera e instala el servicio systemd bot-preservacion.service,
#      lo habilita (arranca solo si el servidor reinicia) y lo arranca.
# ══════════════════════════════════════════════════════════
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CRONOS_CONVERSORES="/opt/tomcat/mercurio-cronos/conversores"
SERVICE_USER="${SUDO_USER:-$(whoami)}"

if [ "$EUID" -ne 0 ]; then
  echo "Ejecuta este script con sudo (necesita instalar un servicio systemd)." >&2
  exit 1
fi

echo "==> Directorio de instalacion: $DIR"

echo "==> Verificando Java..."
JAVA_BIN="$(command -v java || true)"
if [ -z "$JAVA_BIN" ]; then
  echo "ERROR: no se encontro 'java' en el PATH. Instala Java 17 antes de continuar." >&2
  exit 1
fi
JAVA_VERSION_LINE="$("$JAVA_BIN" -version 2>&1 | head -1)"
echo "    $JAVA_BIN -> $JAVA_VERSION_LINE"
if ! "$JAVA_BIN" -version 2>&1 | grep -q '"17\.'; then
  echo "    AVISO: se esperaba Java 17. Version detectada: $JAVA_VERSION_LINE" >&2
fi

echo "==> Enlazando conversores de CRONOS ($CRONOS_CONVERSORES) en conversores/linux/..."
mkdir -p "$DIR/conversores/linux"
for nombre in libreoffice ffmpeg verapdf ghostscript; do
  origen="$CRONOS_CONVERSORES/$nombre"
  destino="$DIR/conversores/linux/$nombre"
  if [ ! -e "$origen" ]; then
    echo "    AVISO: no existe $origen, se omite el enlace de '$nombre'." >&2
    continue
  fi
  # Si lo que trae la carpeta es un directorio/archivo real (no symlink),
  # se reemplaza por el symlink a CRONOS.
  if [ -e "$destino" ] && [ ! -L "$destino" ]; then
    rm -rf "$destino"
  fi
  ln -sfn "$origen" "$destino"
  echo "    $destino -> $origen"
done

echo "==> Revisando config/bot-config.properties..."
CONFIG_FILE="$DIR/config/bot-config.properties"
if [ -f "$CONFIG_FILE" ]; then
  RESPALDO="$CONFIG_FILE.bak-$(date +%Y%m%d%H%M%S)"
  mv "$CONFIG_FILE" "$RESPALDO"
  echo "    Encontrado (de otra maquina) -> respaldado en $RESPALDO"
  echo "    El wizard del frontend pedira BD/SFTP de nuevo en el primer acceso."
else
  echo "    No existe, se creara desde el wizard del frontend."
fi

mkdir -p "$DIR/logs" "$DIR/checkpoint" "$DIR/config"
chmod +x "$DIR/start.sh" "$DIR/stop.sh" "$DIR/instalar-servidor.sh"

echo "==> Generando servicio systemd (usuario: $SERVICE_USER)..."
cat > /etc/systemd/system/bot-preservacion.service <<EOF
[Unit]
Description=Bot de Barrido de Preservacion Digital
After=network.target

[Service]
Type=simple
User=$SERVICE_USER
WorkingDirectory=$DIR
ExecStart=$JAVA_BIN -jar $DIR/bot-preservacion.jar
Restart=on-failure
RestartSec=5
SuccessExitStatus=143

[Install]
WantedBy=multi-user.target
EOF

echo "==> Recargando systemd e iniciando el servicio..."
systemctl daemon-reload
systemctl enable bot-preservacion
systemctl restart bot-preservacion

sleep 3
systemctl --no-pager --full status bot-preservacion || true

IP="$(hostname -I 2>/dev/null | awk '{print $1}')"
echo
echo "==> Listo."
echo "    Abre http://${IP:-<ip-del-servidor>}:8025 para el wizard de BD/SFTP (primer uso)."
echo "    Ver logs en vivo:   journalctl -u bot-preservacion -f"
echo "    Detener/arrancar:   systemctl stop|start bot-preservacion"
echo "    Estado:             systemctl status bot-preservacion"
