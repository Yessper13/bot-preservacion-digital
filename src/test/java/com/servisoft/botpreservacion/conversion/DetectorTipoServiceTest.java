package com.servisoft.botpreservacion.conversion;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifica que un TIFF ya sin compresion (formato destino real de
 * {@link ImagenConversor}) se reconozca como ya preservado, mientras que uno
 * comprimido (LZW) siga requiriendo conversion.
 */
class DetectorTipoServiceTest {

    private final DetectorTipoService detector = new DetectorTipoService();

    @TempDir
    Path temporal;

    @Test
    void tiffSinCompresion_seReconoceComoYaPreservado() throws Exception {
        Path tiff = temporal.resolve("sin_compresion.tiff");
        escribirTiff(tiff, "None");

        assertTrue(detector.yaEsFormatoPreservacion(tiff, "image/tiff"));
    }

    @Test
    void tiffConCompresionLzw_requiereConversion() throws Exception {
        Path tiff = temporal.resolve("comprimido.tiff");
        escribirTiff(tiff, "LZW");

        assertFalse(detector.yaEsFormatoPreservacion(tiff, "image/tiff"));
    }

    @Test
    void extensionTifSinCompresion_seReconoceIgualQueTiff() throws Exception {
        // La deteccion es por contenido (Tika/ImageIO), no por nombre de archivo:
        // un .tif y un .tiff con la misma compresion deben comportarse identico.
        Path tif = temporal.resolve("sin_compresion.tif");
        escribirTiff(tif, "None");

        assertTrue(detector.yaEsFormatoPreservacion(tif, "image/tiff"));
    }

    @Test
    void extensionTifConCompresionLzw_requiereConversionIgualQueTiff() throws Exception {
        Path tif = temporal.resolve("comprimido.tif");
        escribirTiff(tif, "LZW");

        assertFalse(detector.yaEsFormatoPreservacion(tif, "image/tiff"));
    }

    @Test
    void mimeAliasImageXTiff_tambienSeReconoce() throws Exception {
        Path tif = temporal.resolve("alias.tif");
        escribirTiff(tif, "None");

        assertTrue(detector.yaEsFormatoPreservacion(tif, "image/x-tiff"));
    }

    @Test
    void otrosFormatosYaPreservados_sinCambios() {
        assertTrue(detector.yaEsFormatoPreservacion(temporal.resolve("x.svg"), "image/svg+xml"));
        assertTrue(detector.yaEsFormatoPreservacion(temporal.resolve("x.mp4"), "video/mp4"));
        assertFalse(detector.yaEsFormatoPreservacion(temporal.resolve("x.png"), "image/png"));
    }

    private static void escribirTiff(Path destino, String tipoCompresion) throws Exception {
        BufferedImage imagen = new BufferedImage(20, 15, BufferedImage.TYPE_INT_RGB);
        imagen.createGraphics().fillRect(0, 0, 20, 15);

        ImageWriter escritor = ImageIO.getImageWritersByFormatName("TIFF").next();
        try (ImageOutputStream salida = ImageIO.createImageOutputStream(destino.toFile())) {
            escritor.setOutput(salida);
            ImageWriteParam parametros = escritor.getDefaultWriteParam();
            if (parametros.canWriteCompressed()) {
                parametros.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                parametros.setCompressionType(tipoCompresion);
            }
            escritor.write(null, new IIOImage(imagen, null, null), parametros);
        } finally {
            escritor.dispose();
        }
    }
}
