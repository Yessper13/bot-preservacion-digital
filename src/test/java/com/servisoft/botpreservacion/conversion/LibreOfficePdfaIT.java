package com.servisoft.botpreservacion.conversion;

import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.config.CifradoService;
import com.servisoft.botpreservacion.config.RutasAplicacion;
import com.servisoft.botpreservacion.model.ResultadoConversion;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Prueba de integracion con los binarios REALES embebidos:
 * TXT -> PDF/A con LibreOffice + validacion veraPDF (el propio conversor valida:
 * si resultado.exitoso() es true, veraPDF dio PASS).
 *
 * Reproduce el fallo reportado en el barrido SFTP ("El PDF generado NO cumple el
 * perfil PDF/A-2b segun veraPDF") y verifica su correccion: escape de comillas
 * del JSON SelectPdfVersion en Windows + filtro por modulo.
 *
 * Solo corre si los binarios estan presentes en conversores/.
 */
class LibreOfficePdfaIT {

    @TempDir
    Path temporal;

    static boolean binariosDisponibles() {
        RutasAplicacion rutas = new RutasAplicacion();
        return Files.exists(rutas.directorioConversores()
                .resolve("libreoffice").resolve(rutas.esWindows() ? "program/soffice.exe" : "program/soffice"))
                || Files.exists(rutas.directorioConversores().resolve("libreoffice").resolve("libreoffice"));
    }

    @Test
    @EnabledIf("binariosDisponibles")
    void txtSeConvierteAPdfaValidadoPorVeraPdf() throws Exception {
        RutasAplicacion rutas = new RutasAplicacion();
        BotConfigService config = new BotConfigService(rutas, new CifradoService());
        VeraPdfValidador veraPdf = new VeraPdfValidador(rutas, config);
        LibreOfficeConversor conversor = new LibreOfficeConversor(rutas, config, veraPdf);

        assertTrue(conversor.disponible(), "LibreOffice embebido debe estar disponible");
        assertTrue(veraPdf.disponible(), "veraPDF embebido debe estar disponible");

        Path txt = temporal.resolve("documento_prueba.txt");
        Files.writeString(txt, "Documento de prueba del Bot de Preservacion Digital.\n"
                + "Verificacion de conversion a PDF/A con validacion veraPDF.",
                StandardCharsets.UTF_8);

        Path pdf = temporal.resolve("documento_prueba.pdf");
        ResultadoConversion resultado = conversor.convertir(txt, pdf);

        assertTrue(resultado.exitoso(),
                "La conversion debe ser exitosa Y validar PDF/A. Causa: " + resultado.mensajeError());
        assertTrue(Files.size(pdf) > 0, "El PDF/A debe tener contenido");
    }
}
