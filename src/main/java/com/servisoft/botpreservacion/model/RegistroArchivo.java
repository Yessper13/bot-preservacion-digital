package com.servisoft.botpreservacion.model;

import java.time.Instant;

/**
 * Entrada del log de ejecucion inmutable (doc §11.2): cada accion del Bot
 * (convertido, omitido, fallido) con su trazabilidad completa.
 */
public record RegistroArchivo(
        String idEjecucion,
        String rutaArchivo,
        String accion,              // CONVERTIDO | OMITIDO | FALLIDO | NO_REQUERIDA
        String formatoOrigen,
        String formatoDestino,
        String hashSha256Origen,
        String hashSha256Destino,
        Instant fechaUtc,
        long duracionMs,
        String causa) {             // causa del fallo u origen de la omision
}
