package com.servisoft.botpreservacion.conversion;

import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.config.RutasAplicacion;
import com.servisoft.botpreservacion.model.ResultadoConversion;
import com.servisoft.botpreservacion.util.ProcesoExterno;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * FASE 1 — Ofimatica + PDF ordinario -> PDF/A con LibreOffice EMBEBIDO headless (doc §8.2).
 *
 * - Binario en conversores/<so>/libreoffice/ (doc §8.1).
 * - Perfiles aislados por hilo (-env:UserInstallation) — mismo patron de CRONOS.
 * - Flavour PDF/A parametrizable (verapdf.flavour; SelectPdfVersion 1/2/3).
 * - El resultado se valida con veraPDF antes de darse por exitoso.
 *
 * NOTA (doc: incidente de cadena de cancelaciones): se probo un pool de
 * LibreOffice PERSISTENTE via JODConverter para evitar el arranque en frio
 * por documento — mas rapido en el caso normal, pero un documento problematico
 * podia desestabilizar el proceso compartido y arrastrar en cascada la
 * cancelacion de otros documentos SANOS que solo esperaban su turno (confirmado
 * en pruebas reales: 149 documentos, un PDF pesado disparo ~27-32 cancelaciones
 * encadenadas repartidas en rafagas durante toda la ejecucion). Se revirtio a
 * este modelo de PROCESO AISLADO POR DOCUMENTO: mas lento, pero un documento
 * problematico solo se afecta a si mismo — critico en un sistema de
 * preservacion legalmente obligatorio.
 */
@Component
@Order(1)
public class LibreOfficeConversor implements Conversor {

    private static final Set<String> MIMES_SOPORTADOS = Set.of(
            "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.oasis.opendocument.text",
            "application/vnd.oasis.opendocument.spreadsheet",
            "application/vnd.oasis.opendocument.presentation",
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "text/plain", "text/csv", "application/rtf",
            "application/pdf"); // PDF ordinario -> PDF/A tambien pasa por aqui (doc §8.2)
    // HTML/XHTML NO se convierte (doc §6 revisado): renderizar HTML a PDF/A
    // requiere recursos externos (CSS, imagenes, fuentes) que LibreOffice no
    // siempre logra empaquetar de forma que veraPDF acepte, y el HTML es en si
    // mismo un formato abierto y estandar. Ver DetectorTipoService.
    // yaEsFormatoPreservacion: se deja tal cual, solo se calcula su hash.

    private final RutasAplicacion rutas;
    private final BotConfigService config;
    private final VeraPdfValidador veraPdf;

    public LibreOfficeConversor(RutasAplicacion rutas, BotConfigService config,
                                VeraPdfValidador veraPdf) {
        this.rutas = rutas;
        this.config = config;
        this.veraPdf = veraPdf;
    }

    @Override
    public boolean soporta(String mime) {
        return MIMES_SOPORTADOS.contains(mime);
    }

    @Override
    public boolean disponible() {
        return Files.exists(rutaSoffice());
    }

    @Override
    public String nombreYVersion() {
        return "LibreOffice (embebido)";
    }

    @Override
    public String extensionDestino(String mime) {
        return ".pdf";
    }

    @Override
    public ResultadoConversion convertir(Path origen, Path destinoTemporal) {
        long inicio = System.currentTimeMillis();
        try {
            // Chequeo previo (doc: caso 76542.pdf) — un PDF cifrado/protegido con
            // contrasena hace que LibreOffice falle con el generico "source file
            // could not be loaded", indistinguible de un archivo corrupto. Se detecta
            // antes de invocar LibreOffice para dar la causa real.
            if ("pdf".equals(extensionDe(origen)) && esPdfCifrado(origen)) {
                return ResultadoConversion.fallido("documento",
                        "El PDF de origen esta protegido con contrasena (cifrado); "
                        + "LibreOffice no puede abrirlo sin ella");
            }
            Path carpetaSalida = Files.createTempDirectory("bot_lo_salida_");
            String filtroPdfa = construirTokenPdfa(origen);
            // Perfil aislado por hilo para evitar colisiones de socket (doc §8.2)
            Path perfil = Path.of(System.getProperty("java.io.tmpdir"),
                    "lo_thread_" + Thread.currentThread().getId());

            List<String> comando = List.of(
                    rutaSoffice().toString(),
                    "--headless", "--norestore",
                    "-env:UserInstallation=" + perfil.toUri(),
                    "--convert-to", filtroPdfa,
                    "--outdir", carpetaSalida.toString(),
                    origen.toString());

            Duration timeout = Duration.ofSeconds(config.getInt("timeout.libreoffice.seg", 120));
            ProcesoExterno.Resultado resultado = ProcesoExterno.ejecutar(comando, timeout);

            if (resultado.timeout()) {
                return ResultadoConversion.fallido("documento",
                        "LibreOffice supero el timeout de " + timeout.toSeconds() + " s");
            }
            Path generado = buscarPdfGenerado(carpetaSalida);
            if (!resultado.exitoso() || generado == null) {
                return ResultadoConversion.fallido("documento",
                        "LibreOffice no genero el PDF (codigo " + resultado.codigoSalida() + "): "
                        + resultado.salida().strip());
            }
            Files.move(generado, destinoTemporal, StandardCopyOption.REPLACE_EXISTING);

            // Validacion PDF/A obligatoria antes de darlo por exitoso (doc §8.2)
            if (veraPdf.disponible() && !veraPdf.validar(destinoTemporal)) {
                return ResultadoConversion.fallido("documento",
                        "El PDF generado NO cumple el perfil PDF/A-" + flavour() + " segun veraPDF");
            }
            return new ResultadoConversion(true, null, "PDF/A-" + flavour(), null, null, null,
                    0, 0, "BOT-BARRIDO 1.0 + " + nombreYVersion(),
                    Instant.now(), System.currentTimeMillis() - inicio, null);
        } catch (IOException e) {
            return ResultadoConversion.fallido("documento",
                    "Error en la conversion LibreOffice: " + e.getMessage());
        }
    }

    /**
     * Resuelve el binario probando candidatos en orden. En Linux se acepta tambien
     * el wrapper "libreoffice" (script que delega en la instalacion nativa del
     * servidor — mismo patron del despliegue CRONOS en sgdeaqa).
     */
    private Path rutaSoffice() {
        Path carpeta = rutas.directorioConversores().resolve("libreoffice");
        Path[] candidatos = rutas.esWindows()
                ? new Path[]{ carpeta.resolve("program/soffice.exe") }
                : new Path[]{ carpeta.resolve("program/soffice"),
                              carpeta.resolve("soffice"),
                              carpeta.resolve("libreoffice") };
        for (Path candidato : candidatos) {
            if (Files.exists(candidato)) {
                return candidato;
            }
        }
        return candidatos[0]; // ruta esperada (para mensajes de diagnostico)
    }

    /**
     * Token --convert-to con el filtro PDF/A correcto por modulo y el escape de
     * comillas que exige cada SO.
     *
     * (1) El filtro de exportacion depende del modulo que abre el archivo:
     *     Writer (doc/txt/rtf/html), Calc (xls/csv), Impress (ppt) o Draw (pdf/odg).
     *     Forzar writer_pdf_Export sobre otros modulos produce PDF corriente o error.
     * (2) En Windows, ProcessBuilder pasa el argumento crudo y CommandLineToArgvW
     *     ELIMINA las comillas sin backslash: el JSON de SelectPdfVersion llegaba
     *     mutilado y LibreOffice generaba PDF normal (no PDF/A) — que veraPDF
     *     rechazaba. Se escapan como \" solo en Windows.
     */
    private String construirTokenPdfa(Path origen) {
        String filtro = switch (extensionDe(origen)) {
            case "xls", "xlsx", "ods", "csv" -> "calc_pdf_Export";
            case "ppt", "pptx", "odp" -> "impress_pdf_Export";
            case "pdf", "odg" -> "draw_pdf_Export"; // PDF ordinario se abre en Draw
            default -> "writer_pdf_Export";
        };
        String opciones = "{\"SelectPdfVersion\":{\"type\":\"long\",\"value\":\""
                + versionPdfa() + "\"}}";
        if (rutas.esWindows()) {
            opciones = opciones.replace("\"", "\\\"");
        }
        return "pdf:" + filtro + ":" + opciones;
    }

    private String flavour() {
        return config.get("verapdf.flavour", "2b");
    }

    /** SelectPdfVersion de LibreOffice: 1 = PDF/A-1, 2 = PDF/A-2, 3 = PDF/A-3. */
    private String versionPdfa() {
        return flavour().substring(0, 1);
    }

    private Path buscarPdfGenerado(Path carpeta) throws IOException {
        try (Stream<Path> s = Files.list(carpeta)) {
            return s.filter(p -> p.toString().toLowerCase().endsWith(".pdf"))
                    .findFirst().orElse(null);
        }
    }

    private static String extensionDe(Path archivo) {
        String nombre = archivo.getFileName().toString().toLowerCase();
        int punto = nombre.lastIndexOf('.');
        return punto > 0 ? nombre.substring(punto + 1) : "";
    }

    /**
     * Heuristica sin dependencias nuevas: un PDF cifrado declara "/Encrypt" en su
     * trailer, siempre cerca del final del archivo (incluso con actualizaciones
     * incrementales, el trailer vigente es el ultimo). Se leen los ultimos 256 KB
     * en vez de todo el archivo para no cargar en memoria PDFs grandes.
     */
    private static boolean esPdfCifrado(Path origen) {
        final int tamanoCola = 262_144;
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(origen.toFile(), "r")) {
            long tamano = raf.length();
            long desde = Math.max(0, tamano - tamanoCola);
            raf.seek(desde);
            byte[] cola = new byte[(int) (tamano - desde)];
            raf.readFully(cola);
            return new String(cola, java.nio.charset.StandardCharsets.ISO_8859_1).contains("/Encrypt");
        } catch (IOException e) {
            return false; // no se pudo leer: se deja que LibreOffice intente y reporte
        }
    }
}
