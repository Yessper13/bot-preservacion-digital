package com.servisoft.botpreservacion.conversion;

import java.io.IOException;
import java.nio.file.Path;
import org.apache.tika.Tika;
import org.springframework.stereotype.Service;

/**
 * Deteccion del tipo MIME REAL del archivo con Apache Tika (doc §5.2, §6).
 * Nunca se confia en la extension.
 */
@Service
public class DetectorTipoService {

    private final Tika tika = new Tika();

    public String detectarMime(Path archivo) {
        try {
            return tika.detect(archivo);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo detectar el tipo de " + archivo, e);
        }
    }

    /**
     * Deteccion por nombre de archivo (sin contenido). Se usa en el ANALISIS de
     * modos remotos (FTP/SFTP) para no descargar todo el repositorio; el barrido
     * re-detecta por contenido tras descargar (doc §9).
     */
    public String detectarMimePorNombre(String nombreArchivo) {
        return tika.detect(nombreArchivo);
    }

    /**
     * true si el archivo YA esta en su formato de preservacion destino
     * -> se registra NO_REQUERIDA (doc §5.2).
     *
     * Implementado: SVG (destino de vectorial, W3C) y EML/RFC822 (destino de correo).
     * TODO: PDF/A valido (requiere pasar veraPDF: costoso, evaluar), TIFF sin
     *       compresion (leer tag Compression de la cabecera), BWF (chunk bext).
     */
    public boolean yaEsFormatoPreservacion(Path archivo, String mime) {
        return "image/svg+xml".equals(mime)     // vectorial ya preservado (doc §6)
                || "message/rfc822".equals(mime); // correo ya en EML (doc §6)
    }
}
