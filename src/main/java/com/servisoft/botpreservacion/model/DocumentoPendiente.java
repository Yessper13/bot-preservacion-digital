package com.servisoft.botpreservacion.model;

/**
 * Documento resuelto contra MERT_ENRUTAMIENTO_IMAGEN (PK compuesta, doc §7)
 * que aun no tiene preservacion digital registrada.
 */
public record DocumentoPendiente(
        String idDocumento,
        String tipDocumento,
        String idRutaImagen,
        long versionDocumento,
        String rutaArchivo,      // ruta fisica en el repositorio (local/FTP/SFTP)
        String mimeDetectado) {  // tipo real segun Tika, no la extension
}
