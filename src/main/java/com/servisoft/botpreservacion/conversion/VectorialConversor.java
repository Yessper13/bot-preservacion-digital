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
 * FASE 2 — Imagen vectorial: CGM / ODG -> SVG (estandar abierto W3C) con
 * LibreOffice Draw embebido en modo headless (doc §6, §8.2).
 * El SVG de entrada ya es formato de preservacion -> NO_REQUERIDA
 * (lo decide DetectorTipoService antes de llegar aqui).
 */
@Component
@Order(4)
public class VectorialConversor implements Conversor {

    private static final Set<String> MIMES_VECTORIAL = Set.of(
            "image/cgm",
            "application/vnd.oasis.opendocument.graphics");

    private final RutasAplicacion rutas;
    private final BotConfigService config;

    public VectorialConversor(RutasAplicacion rutas, BotConfigService config) {
        this.rutas = rutas;
        this.config = config;
    }

    @Override
    public boolean soporta(String mime) {
        return MIMES_VECTORIAL.contains(mime);
    }

    @Override
    public boolean disponible() {
        return Files.exists(rutaSoffice());
    }

    @Override
    public String nombreYVersion() {
        return "LibreOffice Draw (vectorial -> SVG)";
    }

    @Override
    public String extensionDestino(String mimeDetectado) {
        return ".svg";
    }

    @Override
    public ResultadoConversion convertir(Path origen, Path destinoTemporal) {
        long inicio = System.currentTimeMillis();
        try {
            Path carpetaSalida = Files.createTempDirectory("bot_svg_salida_");
            Path perfil = Path.of(System.getProperty("java.io.tmpdir"),
                    "lo_thread_" + Thread.currentThread().getId());

            List<String> comando = List.of(
                    rutaSoffice().toString(),
                    "--headless", "--norestore",
                    "-env:UserInstallation=" + perfil.toUri(),
                    "--convert-to", "svg",
                    "--outdir", carpetaSalida.toString(),
                    origen.toString());

            Duration timeout = Duration.ofSeconds(config.getInt("timeout.libreoffice.seg", 120));
            ProcesoExterno.Resultado resultado = ProcesoExterno.ejecutar(comando, timeout);

            if (resultado.timeout()) {
                return ResultadoConversion.fallido("vectorial",
                        "LibreOffice supero el timeout de " + timeout.toSeconds() + " s");
            }
            Path generado = buscarSvgGenerado(carpetaSalida);
            if (!resultado.exitoso() || generado == null) {
                return ResultadoConversion.fallido("vectorial",
                        "LibreOffice no genero el SVG (codigo " + resultado.codigoSalida() + "): "
                        + resultado.salida().strip());
            }
            Files.move(generado, destinoTemporal, StandardCopyOption.REPLACE_EXISTING);

            return new ResultadoConversion(true, null, "SVG (W3C)", null, null, null,
                    0, 0, "BOT-BARRIDO 1.0 + " + nombreYVersion(),
                    Instant.now(), System.currentTimeMillis() - inicio, null);
        } catch (IOException e) {
            return ResultadoConversion.fallido("vectorial",
                    "Error en la conversion a SVG: " + e.getMessage());
        }
    }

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
        return candidatos[0];
    }

    private Path buscarSvgGenerado(Path carpeta) throws IOException {
        try (Stream<Path> s = Files.list(carpeta)) {
            return s.filter(p -> p.toString().toLowerCase().endsWith(".svg"))
                    .findFirst().orElse(null);
        }
    }
}
