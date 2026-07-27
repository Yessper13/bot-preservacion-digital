package com.servisoft.botpreservacion.model;

import java.time.Instant;

/**
 * Una fila del historial de ejecuciones (barridos programados o manuales),
 * reconstruida a partir de MERT_AUDI (INICIO_BARRIDO + FIN_BARRIDO) y, cuando
 * la ejecucion no llego a finalizar (p. ej. caida de la aplicacion), del
 * checkpoint en disco.
 */
public record HistorialEjecucion(
        String idEjecucion,
        String estado,           // FINALIZADO | DETENIDO | ERROR | INTERRUMPIDO
        String rutaAnalizada,
        String modoAcceso,
        Instant inicio,
        Instant fin,             // null si no hay fila FIN_BARRIDO (interrumpida)
        Integer totalRecorridos, // null cuando se reconstruye solo desde checkpoint
        int procesados,
        int exitosos,
        int fallidos,
        int omitidos) {
}
