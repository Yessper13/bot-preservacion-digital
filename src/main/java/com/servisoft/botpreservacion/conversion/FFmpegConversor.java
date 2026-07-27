package com.servisoft.botpreservacion.conversion;

import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.config.RutasAplicacion;
import com.servisoft.botpreservacion.model.ResultadoConversion;
import com.servisoft.botpreservacion.util.ProcesoExterno;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * FASE 1 — Audio -> BWF y Video -> MJ2 con FFmpeg EMBEBIDO (doc §8.2).
 * Binario estatico GPL (incluye codec jpeg2000) en conversores/<so>/ffmpeg/.
 * Timeout configurable: timeout.ffmpeg.seg (por defecto 600, doc §12).
 */
@Component
@Order(3)
public class FFmpegConversor implements Conversor {

    private final RutasAplicacion rutas;
    private final BotConfigService config;

    public FFmpegConversor(RutasAplicacion rutas, BotConfigService config) {
        this.rutas = rutas;
        this.config = config;
    }

    @Override
    public boolean soporta(String mime) {
        return mime != null && (mime.startsWith("audio/") || mime.startsWith("video/"));
    }

    @Override
    public boolean disponible() {
        return Files.exists(rutaFfmpeg());
    }

    @Override
    public String nombreYVersion() {
        return "FFmpeg (embebido, build GPL)";
    }

    @Override
    public String extensionDestino(String mime) {
        return mime.startsWith("audio/") ? ".wav" : ".mj2";
    }

    @Override
    public ResultadoConversion convertir(Path origen, Path destinoTemporal) {
        long inicio = System.currentTimeMillis();
        String mime = origen.getFileName().toString(); // informativo; el MIME real llega por soporta()
        boolean esAudio = destinoTemporal.getFileName().toString().endsWith(".wav");

        List<String> comando = esAudio
                // Audio -> BWF: PCM 16 bits con chunk BEXT (doc §6)
                ? List.of(rutaFfmpeg().toString(), "-y", "-i", origen.toString(),
                        "-c:a", "pcm_s16le", "-write_bext", "1", destinoTemporal.toString())
                // Video -> Motion JPEG 2000 (doc §6). Requiere build GPL con codec jpeg2000.
                // El muxer "mj2" no existe en FFmpeg (builds recientes dan "Unknown format
                // 'mj2'" si se deja que la extension elija el formato); el contenedor MJ2
                // correcto se logra con el muxer "mov" forzando el brand ISO "mjp2".
                : List.of(rutaFfmpeg().toString(), "-y", "-i", origen.toString(),
                        "-c:v", "jpeg2000", "-c:a", "pcm_s16le",
                        "-f", "mov", "-brand", "mjp2", destinoTemporal.toString());

        Duration timeout = Duration.ofSeconds(config.getInt("timeout.ffmpeg.seg", 600));
        ProcesoExterno.Resultado resultado = ProcesoExterno.ejecutar(comando, timeout);

        if (resultado.timeout()) {
            return ResultadoConversion.fallido(mime,
                    "FFmpeg supero el timeout de " + timeout.toSeconds() + " s");
        }
        if (!resultado.exitoso() || !Files.exists(destinoTemporal)) {
            return ResultadoConversion.fallido(mime,
                    "FFmpeg fallo (codigo " + resultado.codigoSalida() + "): "
                    + ultimasLineas(resultado.salida(), 5));
        }
        return new ResultadoConversion(true, null,
                esAudio ? "BWF (Broadcast Wave Format)" : "MJ2 (Motion JPEG 2000)",
                null, null, null, 0, 0,
                "BOT-BARRIDO 1.0 + " + nombreYVersion(),
                Instant.now(), System.currentTimeMillis() - inicio, null);
    }

    public Path rutaFfmpeg() {
        String binario = rutas.esWindows() ? "ffmpeg.exe" : "ffmpeg";
        return rutas.directorioConversores().resolve("ffmpeg").resolve(binario);
    }

    /** true si el build reporta el codec jpeg2000 (autodiagnostico, doc §8.1). */
    public boolean soportaJpeg2000() {
        if (!disponible()) {
            return false;
        }
        ProcesoExterno.Resultado r = ProcesoExterno.ejecutar(
                List.of(rutaFfmpeg().toString(), "-codecs"), Duration.ofSeconds(30));
        return r.exitoso() && r.salida().toLowerCase().contains("jpeg2000");
    }

    private static String ultimasLineas(String texto, int n) {
        String[] lineas = texto.strip().split("\\R");
        int desde = Math.max(0, lineas.length - n);
        return String.join(" | ", java.util.Arrays.copyOfRange(lineas, desde, lineas.length));
    }
}
