package com.servisoft.botpreservacion.conversion;

import com.servisoft.botpreservacion.model.ResultadoConversion;
import java.nio.file.Path;

/**
 * Contrato comun de los conversores (doc §8.2).
 * El primer conversor (por @Order) que declare soporte para el MIME detectado
 * procesa el archivo — mismo patron que CRONOS. El MIME lo detecta Tika.
 */
public interface Conversor {

    /** true si esta familia de contenido es responsabilidad de este conversor. */
    boolean soporta(String mimeDetectado);

    /** true si el binario/libreria esta disponible (autodiagnostico, doc §8.1). */
    boolean disponible();

    /** Nombre y version para HERRAMIENTA_VERSION y el semaforo del dashboard. */
    String nombreYVersion();

    /** Extension del archivo de preservacion generado (".pdf", ".tiff", ".wav", ".mj2"...). */
    String extensionDestino(String mimeDetectado);

    /**
     * Convierte origen -> destinoTemporal (un TEMPORAL dentro de preservacion/;
     * el renombrado definitivo lo hace BarridoService tras verificar el hash, doc §5.1).
     * El conversor llena exitoso/formatoDestino/duracion/herramienta; hashes, tamanos
     * y ruta final los completa BarridoService.
     */
    ResultadoConversion convertir(Path origen, Path destinoTemporal);
}
