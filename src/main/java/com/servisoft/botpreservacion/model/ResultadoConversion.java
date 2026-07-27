package com.servisoft.botpreservacion.model;

import java.time.Instant;

/**
 * Resultado de una conversion individual. Alimenta MERT_PRESERVACION_METADATOS
 * con los mismos metadatos que registra CRONOS (doc §5.4) y el log de ejecucion (§11.2).
 */
public record ResultadoConversion(
        boolean exitoso,
        String formatoOrigen,
        String formatoDestino,
        String rutaDestino,          // dentro de preservacion/ (doc §5.1)
        String hashSha256Origen,
        String hashSha256Destino,
        long tamanoBytesOrigen,
        long tamanoBytesDestino,
        String herramientaVersion,   // "BOT-BARRIDO x.y + <conversor>"
        Instant fechaConversionUtc,
        long duracionMs,
        String mensajeError) {

    public static ResultadoConversion fallido(String formatoOrigen, String mensajeError) {
        return new ResultadoConversion(false, formatoOrigen, null, null, null, null,
                0, 0, null, Instant.now(), 0, mensajeError);
    }
}
