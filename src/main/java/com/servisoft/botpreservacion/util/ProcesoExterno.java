package com.servisoft.botpreservacion.util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Ejecucion de conversores externos (LibreOffice, FFmpeg, veraPDF) con timeout
 * configurable (doc §8.2, §12). Captura stdout+stderr para el log de ejecucion.
 */
public final class ProcesoExterno {

    public record Resultado(int codigoSalida, String salida, boolean timeout) {
        public boolean exitoso() {
            return !timeout && codigoSalida == 0;
        }
    }

    private ProcesoExterno() {
    }

    public static Resultado ejecutar(List<String> comando, Duration limite) {
        try {
            Process proceso = new ProcessBuilder(comando)
                    .redirectErrorStream(true)
                    .start();
            // Leer la salida en hilo aparte para no bloquear el buffer del proceso
            StringBuilder salida = new StringBuilder();
            Thread lector = new Thread(() -> {
                try (var in = proceso.getInputStream()) {
                    byte[] buffer = new byte[4096];
                    int leidos;
                    while ((leidos = in.read(buffer)) != -1) {
                        synchronized (salida) {
                            salida.append(new String(buffer, 0, leidos, StandardCharsets.UTF_8));
                        }
                    }
                } catch (IOException ignorada) {
                    // el proceso termino o fue destruido
                }
            });
            lector.setDaemon(true);
            lector.start();

            boolean termino = proceso.waitFor(limite.toMillis(), TimeUnit.MILLISECONDS);
            if (!termino) {
                proceso.destroyForcibly();
                synchronized (salida) {
                    return new Resultado(-1, salida.toString(), true);
                }
            }
            lector.join(2000);
            synchronized (salida) {
                return new Resultado(proceso.exitValue(), salida.toString(), false);
            }
        } catch (IOException e) {
            return new Resultado(-1, "No se pudo iniciar el proceso: " + e.getMessage(), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Resultado(-1, "Proceso interrumpido", false);
        }
    }
}
