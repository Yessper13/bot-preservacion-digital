package com.servisoft.botpreservacion.conversion;

import com.servisoft.botpreservacion.model.ResultadoConversion;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pruebas de la mecanica de conversion sin binarios externos ni BD:
 * raster -> TIFF (fase 1), ZIP y MBOX -> paquete (fase 2), escritura EML.
 */
class ConversionFase2Test {

    @TempDir
    Path temporal;

    @Test
    void imagenPngSeConvierteATiff() throws Exception {
        Path png = temporal.resolve("imagen.png");
        BufferedImage imagen = new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB);
        imagen.createGraphics().fillRect(0, 0, 40, 30);
        ImageIO.write(imagen, "PNG", png.toFile());

        Path tiff = temporal.resolve("imagen.tiff");
        ResultadoConversion resultado = new ImagenConversor().convertir(png, tiff);

        assertTrue(resultado.exitoso(), "La conversion PNG->TIFF debe ser exitosa");
        assertTrue(Files.size(tiff) > 0, "El TIFF debe tener contenido");
        BufferedImage relectura = ImageIO.read(tiff.toFile());
        assertEquals(40, relectura.getWidth());
    }

    @Test
    void zipSeExtraeConSusArchivosInternos() throws Exception {
        Path zip = temporal.resolve("paquete.zip");
        try (ZipOutputStream salida = new ZipOutputStream(Files.newOutputStream(zip))) {
            salida.putNextEntry(new ZipEntry("documento.txt"));
            salida.write("contenido uno".getBytes(StandardCharsets.UTF_8));
            salida.closeEntry();
            salida.putNextEntry(new ZipEntry("subcarpeta/otro.txt"));
            salida.write("contenido dos".getBytes(StandardCharsets.UTF_8));
            salida.closeEntry();
        }

        List<Path> internos = new ContenedorProcessor()
                .extraer(zip, "application/zip", temporal.resolve("extraccion"));

        assertEquals(2, internos.size(), "Deben extraerse los 2 archivos internos");
        assertTrue(internos.stream().anyMatch(p -> p.getFileName().toString().equals("otro.txt")));
    }

    @Test
    void mboxSeDivideEnMensajesEml() throws Exception {
        String mbox = """
                From remitente@dominio.co Thu Jan 01 10:00:00 2026
                From: remitente@dominio.co
                Subject: Primer mensaje

                Cuerpo del primer mensaje.
                From otra@dominio.co Thu Jan 02 11:00:00 2026
                From: otra@dominio.co
                Subject: Segundo mensaje

                Cuerpo del segundo mensaje.
                """;
        Path archivoMbox = temporal.resolve("buzon.mbox");
        Files.writeString(archivoMbox, mbox, StandardCharsets.UTF_8);

        List<Path> emls = new AlmacenCorreoProcessor()
                .extraerMensajes(archivoMbox, "application/mbox", temporal.resolve("correos"));

        assertEquals(2, emls.size(), "El MBOX debe dividirse en 2 mensajes EML");
        assertTrue(Files.readString(emls.get(0)).contains("Primer mensaje"));
        assertTrue(Files.readString(emls.get(1)).contains("Segundo mensaje"));
    }

    @Test
    void emlSeEscribeConAdjuntoEmbebido() throws Exception {
        Path eml = temporal.resolve("mensaje.eml");
        EmlEscritor.escribir(eml, "remitente@dominio.co", "destino@dominio.co",
                "Asunto de prueba", new java.util.Date(),
                "Cuerpo en texto plano", null,
                List.of(new EmlEscritor.Adjunto("anexo.txt",
                        "datos del anexo".getBytes(StandardCharsets.UTF_8))));

        String contenido = Files.readString(eml, StandardCharsets.ISO_8859_1);
        assertTrue(contenido.contains("Subject:"), "Debe tener cabecera Subject");
        assertTrue(contenido.contains("anexo.txt"), "Debe incluir el adjunto embebido");
        assertTrue(contenido.contains("multipart/mixed") || contenido.contains("Content-Type"),
                "Debe ser un MIME valido");
    }
}
