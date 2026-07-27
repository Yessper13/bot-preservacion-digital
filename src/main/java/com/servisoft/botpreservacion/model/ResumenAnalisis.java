package com.servisoft.botpreservacion.model;

import java.util.List;

/**
 * Resultado del analisis / modo diagnostico (solo lectura, doc §4.1 paso 6).
 * Alimenta las tarjetas de metricas del dashboard (doc §10).
 */
public record ResumenAnalisis(
        String idAnalisis,
        String rutaAnalizada,
        String modoAcceso,          // local | ftp | sftp — lo reutiliza el barrido
        String estado,              // EN_CURSO | FINALIZADO | ERROR
        int totalArchivos,
        int conPreservacion,        // EXITOSO + NO_REQUERIDA
        int sinPreservacion,        // cifra principal del dashboard
        int fallidosDefinitivos,
        int enColaCronos,           // PENDIENTE / PROCESANDO / FALLIDO
        int excluidos,              // plantillas sin firmar (doc §5.3)
        int noVinculables,          // sin correspondencia en MERT_ENRUTAMIENTO_IMAGEN
        List<DocumentoPendiente> pendientes,     // sin registro: a procesar
        List<DocumentoPendiente> reprocesables,  // FALLIDO_DEFINITIVO: opt-in (doc §5.2)
        List<ResumenRuta> porRuta,               // desglose por ruta seleccionada
        List<String> noVinculablesLista,         // rutas exactas de los "no vinculables", para diagnostico
        String mensajeError) {
}
