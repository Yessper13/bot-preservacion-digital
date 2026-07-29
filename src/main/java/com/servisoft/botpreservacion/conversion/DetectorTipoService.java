package com.servisoft.botpreservacion.conversion;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageInputStream;
import org.apache.tika.Tika;
import org.springframework.stereotype.Service;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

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
     * Implementado: SVG (destino de vectorial, W3C), EML/RFC822 (destino de correo),
     * VIDEO y HTML/XHTML (doc §6 revisado):
     * - VIDEO: el que llega a este bot (celulares, CCTV, videollamadas, redes
     *   sociales) ya viene comprimido con codecs modernos (H.264/H.265); no hay
     *   conversion de preservacion que lo mejore — recomprimirlo (a MJ2 o a
     *   cualquier otro formato) lo degrada sin necesidad.
     * - HTML/XHTML: es en si mismo un formato abierto y estandar (doc: caso
     *   76523.html); convertirlo a PDF/A via LibreOffice depende de recursos
     *   externos (CSS, imagenes, fuentes) que no siempre logra empaquetar de forma
     *   que veraPDF acepte, y no aporta nada sobre dejarlo en su formato original.
     * TIFF (extension .tif o .tiff — la deteccion es por contenido via Tika/ImageIO,
     * la extension del archivo es irrelevante): solo se considera ya preservado si
     * viene SIN compresion (tag TIFF Compression = 1 / "None"), que es el formato
     * destino real de {@link ImagenConversor} (doc §6: "TIFF sin compresion"). Un
     * TIFF comprimido (LZW, CCITT, JPEG-in-TIFF, etc.) SI debe reconvertirse, porque
     * recomprimirlo a "sin compresion" es justo la mejora de preservacion que
     * persigue este bot — a diferencia de video, donde no existe una mejora real posible.
     * <p>
     * En todos los casos NO_REQUERIDA se deja el archivo tal cual, solo se calcula
     * su hash y se documenta (nombre/hash/peso) en MERT_ENRUTAMIENTO_IMAGEN.
     * TODO: PDF/A valido (requiere pasar veraPDF: costoso, evaluar), BWF (chunk bext).
     */
    public boolean yaEsFormatoPreservacion(Path archivo, String mime) {
        return "image/svg+xml".equals(mime)      // vectorial ya preservado (doc §6)
                || "message/rfc822".equals(mime)  // correo ya en EML (doc §6)
                || "text/html".equals(mime)       // doc §6 revisado (caso 76523.html)
                || "application/xhtml+xml".equals(mime)
                || (mime != null && mime.startsWith("video/")) // doc §6 revisado
                || (esTiff(mime) && tiffSinCompresion(archivo));
    }

    /** MIME de TIFF, cubriendo tanto la variante canonica como el alias que puede devolver Tika. */
    private static boolean esTiff(String mime) {
        return "image/tiff".equals(mime) || "image/x-tiff".equals(mime);
    }

    /**
     * Lee la metadata estandar de ImageIO (formato {@code javax_imageio_1.0}, comun
     * a cualquier plugin, incluido TwelveMonkeys) para saber si el TIFF ya esta sin
     * compresion. Si no se puede leer la metadata, se asume que SI requiere
     * conversion (mas seguro reconvertir de mas que dejar pasar un TIFF comprimido).
     */
    private boolean tiffSinCompresion(Path archivo) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(archivo.toFile())) {
            if (iis == null) {
                return false;
            }
            Iterator<ImageReader> lectores = ImageIO.getImageReaders(iis);
            if (!lectores.hasNext()) {
                return false;
            }
            ImageReader lector = lectores.next();
            try {
                lector.setInput(iis);
                IIOMetadata metadata = lector.getImageMetadata(0);
                Element raiz = (Element) metadata.getAsTree("javax_imageio_1.0");
                NodeList compresiones = raiz.getElementsByTagName("Compression");
                if (compresiones.getLength() == 0) {
                    return false;
                }
                NodeList tipos = ((Element) compresiones.item(0)).getElementsByTagName("CompressionTypeName");
                if (tipos.getLength() == 0) {
                    return false;
                }
                Node atributo = tipos.item(0).getAttributes().getNamedItem("value");
                String tipo = atributo == null ? null : atributo.getNodeValue();
                return "None".equalsIgnoreCase(tipo);
            } finally {
                lector.dispose();
            }
        } catch (Exception e) {
            return false;
        }
    }
}
