package com.servisoft.botpreservacion.model;

import java.time.Instant;
import java.util.List;

/**
 * Informe consolidado de un barrido para mostrar EN PANTALLA al finalizar
 * (doc §11.3): totales + detalle completo de cada archivo procesado.
 * La descarga solo se ofrece en Excel (formato unico solicitado por el cliente).
 */
public record InformeBarrido(
        String idBarrido,
        String estado,
        Instant inicioUtc,
        Instant finUtc,
        int totales,
        int procesados,
        int exitosos,
        int fallidos,
        int omitidos,
        List<RegistroArchivo> registros) {
}
