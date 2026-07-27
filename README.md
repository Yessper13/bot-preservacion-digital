# Bot de Barrido de Preservación Digital

Robot de conversión masiva de archivos históricos a formatos de preservación digital
a largo plazo (AGN / MINTIC 2017). Complemento de **Mercurio C.R.O.N.O.S.**: cierra la
brecha histórica de documentos que nunca fueron encolados ni convertidos por el motor.

**Documentación de diseño:** `Secretaria de educacion/documentacion/bot preservacion digital/`
`Documentacion desarrollo - Bot de barrido preservacion digital.html` (v1.1) — las
referencias `doc §N` en el código apuntan a sus secciones.

## Stack

- Java 17 + Spring Boot 3 (puerto fijo **8025**; CRONOS usa 8024)
- Frontend SPA embebido en `resources/static` (sin CDN)
- Oracle (esquema Mercurio existente): `MERT_ENRUTAMIENTO_IMAGEN`,
  `MERT_PRESERVACION_METADATOS`, `MERT_AUDI`
- Conversores **embebidos** en `conversores/win|linux/` (LibreOffice, FFmpeg, veraPDF)
- Acceso al repositorio: local, FTP (Commons Net) o SFTP (sshj)

## Principios no negociables

1. El convertido va a la carpeta `preservacion/` de la ruta analizada;
   **el original nunca se reemplaza ni se elimina** (filosofía CRONOS).
2. Nunca duplicar: lo ya registrado como `EXITOSO`/`NO_REQUERIDA` se salta;
   lo que está en manos de CRONOS (`PENDIENTE`/`PROCESANDO`/`FALLIDO`) no se toca.
3. Verificación SHA-256 obligatoria antes del renombrado definitivo.
4. El examinador de rutas se usa solo en la selección inicial;
   `preservacion/` nunca se selecciona (se deriva automáticamente).

## Compilar y ejecutar

```bash
mvn clean package
# copiar target/bot-preservacion.jar junto a start.bat / start.sh
# colocar los binarios en conversores/ (ver conversores/LEEME.txt)
# Windows: start.bat / stop.bat   ·   Linux: chmod +x start.sh stop.sh && ./start.sh
```

Al abrir `http://localhost:8025`, si la BD no está configurada el frontend
muestra el wizard de conexión (los valores quedan cifrados en
`config/bot-config.properties`).

## Estado — Fase 1 implementada

| Componente | Estado |
|---|---|
| Estructura, controladores REST, modelos | ✔ |
| Cifrado AES-256/GCM con clave derivada de la máquina | ✔ |
| Configuración local + BD Oracle dinámica (wizard) | ✔ |
| FileSystem local / FTP / SFTP (escritura atómica + verificación) | ✔ |
| Conversores: imágenes→TIFF (TwelveMonkeys), ofimática/PDF→PDF/A (LibreOffice + veraPDF), audio→BWF y video→MJ2 (FFmpeg) | ✔ |
| Análisis (diagnóstico solo lectura) + lógica de salto (doc §5.2) | ✔ |
| Barrido completo: SHA-256, checkpoint, detención ordenada, límite por ejecución | ✔ |
| Informe CSV/Excel + notificación SMTP + log JSONL inmutable | ✔ |
| Modo programado (cron dinámico sin reinicio) | ✔ |
| Auditoría `MERT_AUDI` (best-effort; secuencia configurable) | ✔ |
| Registro de la ruta seleccionada en `MERT_CONFIG` (patrón CARTATEMP) | ✔ |
| Frontend SPA completo (wizard BD/FTP/SFTP, examinador, dashboard, monitor de barrido, programación) | ✔ |
| **Fase 2** — contenedores ZIP/GZIP/RAR (paquete en `preservacion/<base>_contenido/`) | ✔ |
| **Fase 2** — correo: MSG→EML (adjuntos embebidos), PST/OST y MBOX → un .eml por mensaje | ✔ |
| **Fase 2** — vectorial: ODG/CGM → SVG (LibreOffice Draw); SVG entrante → NO_REQUERIDA | ✔ |
| Pruebas unitarias de conversión (raster, ZIP, MBOX, EML) | ✔ 4/4 |

**Verificado:** compila (`mvn package`), arranca en :8025, `/api/estado` reporta el
semáforo de conversores y `/api/explorador` navega el disco.

### Pendientes que bloquean la primera ejecución real (doc §16)

1. `bd.matching.sql` — el SQL de matching archivo↔`MERT_ENRUTAMIENTO_IMAGEN`
   depende de las columnas reales de ruta del esquema del cliente (§16.3).
   Sin él, el análisis falla con un mensaje explicativo.
2. `bd.audi.secuencia` — nombre real de la secuencia de `IDAUDI` (§16.5);
   mientras tanto la auditoría es best-effort (no interrumpe el barrido).
3. Colocar los binarios en `conversores/win|linux/` (ver `conversores/LEEME.txt`).
4. `bd.matching.plantillas-sql` — criterio de plantillas sin firmar (§16.4); sin
   configurar, no se excluye nada.
