package com.servisoft.botpreservacion.conversion;

import com.servisoft.botpreservacion.model.ResultadoConversion;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Set;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * FASE 1 — Imagenes raster -> TIFF sin compresion (doc §6, §8.2) con
 * TwelveMonkeys ImageIO en el classpath. Siempre disponible.
 * (Alternativa JP2 sin perdida: pendiente doc §16.2.)
 */
@Component
@Order(2)
public class ImagenConversor implements Conversor {

    private static final Set<String> MIMES_RASTER = Set.of(
            "image/jpeg", "image/jp2", "image/png", "image/bmp",
            "image/gif", "image/x-xpixmap", "image/tiff");

    @Override
    public boolean soporta(String mime) {
        return MIMES_RASTER.contains(mime);
    }

    @Override
    public boolean disponible() {
        return true; // classpath
    }

    @Override
    public String nombreYVersion() {
        return "TwelveMonkeys ImageIO";
    }

    @Override
    public String extensionDestino(String mime) {
        return ".tiff";
    }

    @Override
    public ResultadoConversion convertir(Path origen, Path destinoTemporal) {
        long inicio = System.currentTimeMillis();
        try {
            BufferedImage imagen = ImageIO.read(origen.toFile());
            if (imagen == null) {
                return ResultadoConversion.fallido("imagen",
                        "ImageIO no pudo decodificar el archivo: " + origen.getFileName());
            }
            ImageWriter escritor = ImageIO.getImageWritersByFormatName("TIFF").next();
            try (ImageOutputStream salida = ImageIO.createImageOutputStream(destinoTemporal.toFile())) {
                ImageWriteParam parametros = escritor.getDefaultWriteParam();
                if (parametros.canWriteCompressed()) {
                    parametros.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    parametros.setCompressionType("None"); // TIFF SIN compresion (doc §6)
                }
                escritor.setOutput(salida);
                escritor.write(null, new IIOImage(imagen, null, null), parametros);
            } finally {
                escritor.dispose();
            }
            return new ResultadoConversion(true, null, "TIFF sin compresion", null, null, null,
                    0, 0, "BOT-BARRIDO 1.0 + " + nombreYVersion(),
                    Instant.now(), System.currentTimeMillis() - inicio, null);
        } catch (Exception e) {
            return ResultadoConversion.fallido("imagen",
                    "Error convirtiendo a TIFF: " + e.getMessage());
        }
    }
}
