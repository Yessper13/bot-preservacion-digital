package com.servisoft.botpreservacion.conversion;

import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.config.RutasAplicacion;
import com.servisoft.botpreservacion.util.ProcesoExterno;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * FASE 1 — Validacion PDF/A post-conversion con veraPDF EMBEBIDO (doc §8.2).
 * Perfil parametrizable: verapdf.flavour (valor por defecto pendiente, doc §16.1).
 * Ninguna conversion a PDF/A se da por exitosa sin esta validacion.
 */
@Component
public class VeraPdfValidador {

    private final RutasAplicacion rutas;
    private final BotConfigService config;

    public VeraPdfValidador(RutasAplicacion rutas, BotConfigService config) {
        this.rutas = rutas;
        this.config = config;
    }

    public boolean disponible() {
        return Files.exists(rutaVeraPdf());
    }

    /** true si el PDF cumple el perfil configurado (ej. 1b, 2b). */
    public boolean validar(Path pdf) {
        String flavour = config.get("verapdf.flavour", "2b");
        ProcesoExterno.Resultado resultado = ProcesoExterno.ejecutar(
                List.of(rutaVeraPdf().toString(),
                        "--flavour", flavour,
                        "--format", "text",
                        pdf.toString()),
                Duration.ofSeconds(120));
        // Salida en formato text: "PASS <archivo>" o "FAIL <archivo>"
        return resultado.exitoso() && resultado.salida().stripLeading().startsWith("PASS");
    }

    /**
     * Resuelve el CLI real de veraPDF probando candidatos en orden.
     * OJO Windows: el verapdf.bat que viene JUNTO al jar de IzPack es el lanzador
     * del INSTALADOR, no el CLI — por eso se exige la instalacion en
     * conversores/win/verapdf/verapdf-install/ (mismo patron del manual CRONOS).
     */
    public Path rutaVeraPdf() {
        Path carpeta = rutas.directorioConversores().resolve("verapdf");
        Path[] candidatos = rutas.esWindows()
                ? new Path[]{ carpeta.resolve("verapdf-install/verapdf.bat") }
                : new Path[]{ carpeta.resolve("verapdf"),
                              carpeta.resolve("verapdf-install/verapdf") };
        for (Path candidato : candidatos) {
            if (Files.exists(candidato)) {
                return candidato;
            }
        }
        return candidatos[0]; // ruta esperada (para mensajes de diagnostico)
    }
}
