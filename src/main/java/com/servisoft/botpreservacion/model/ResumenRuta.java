package com.servisoft.botpreservacion.model;

/**
 * Desglose del analisis POR RUTA seleccionada (analisis multi-ruta):
 * cuantos documentos hay en cada ruta y en que clasificacion cayeron.
 */
public record ResumenRuta(
        String ruta,
        int totalArchivos,
        int conPreservacion,
        int sinPreservacion,
        int fallidosDefinitivos,
        int enColaCronos,
        int excluidos,
        int noVinculables) {
}
