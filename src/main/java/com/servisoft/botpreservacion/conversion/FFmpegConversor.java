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
 * FASE 1 — Audio -> BWF con FFmpeg EMBEBIDO (doc §8.2 revisado).
 * Video NO se convierte (doc §6 revisado): el material que llega a este bot
 * (celulares, CCTV, videollamadas, redes sociales) ya viene comprimido con
 * codecs modernos (H.264/H.265/etc.); no hay formato de preservacion que lo
 * mejore, y recomprimirlo (a MJ2 o a cualquier otro) lo degrada sin necesidad.
 * DetectorTipoService.yaEsFormatoPreservacion marca todo video/* como
 * NO_REQUERIDA antes de llegar aqui: solo se calcula su hash y se documenta.
 * MJ2 seguiria siendo apropiado para masters sin comprimir (cine digital
 * RAW/ProRes, captura de cinta magnetica, renders cientificos bit-exactos),
 * pero ese caso no aplica al material de este bot y no esta implementado.
 * Binario estatico GPL en conversores/<so>/ffmpeg/.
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
        return mime != null && mime.startsWith("audio/");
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
        return ".wav";
    }

    @Override
    public ResultadoConversion convertir(Path origen, Path destinoTemporal) {
        long inicio = System.currentTimeMillis();
        String mime = origen.getFileName().toString(); // informativo; el MIME real llega por soporta()

        // Audio -> BWF: PCM 16 bits con chunk BEXT (doc §6)
        List<String> comando = List.of(rutaFfmpeg().toString(), "-y", "-i", origen.toString(),
                "-c:a", "pcm_s16le", "-write_bext", "1", destinoTemporal.toString());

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
        return new ResultadoConversion(true, null, "BWF (Broadcast Wave Format)",
                null, null, null, 0, 0,
                "BOT-BARRIDO 1.0 + " + nombreYVersion(),
                Instant.now(), System.currentTimeMillis() - inicio, null);
    }

    public Path rutaFfmpeg() {
        String binario = rutas.esWindows() ? "ffmpeg.exe" : "ffmpeg";
        return rutas.directorioConversores().resolve("ffmpeg").resolve(binario);
    }

    private static String ultimasLineas(String texto, int n) {
        String[] lineas = texto.strip().split("\\R");
        int desde = Math.max(0, lineas.length - n);
        return String.join(" | ", java.util.Arrays.copyOfRange(lineas, desde, lineas.length));
    }
}
