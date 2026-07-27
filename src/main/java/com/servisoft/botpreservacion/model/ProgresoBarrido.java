package com.servisoft.botpreservacion.model;

/**
 * Progreso en tiempo real de un barrido (endpoint /api/barrido/{id}/progreso, doc §10).
 */
public record ProgresoBarrido(
        String idBarrido,
        String estado,          // EN_CURSO | DETENIDO | FINALIZADO
        int totales,
        int procesados,
        int exitosos,
        int fallidos,
        int omitidos,
        String archivoActual) {
}
