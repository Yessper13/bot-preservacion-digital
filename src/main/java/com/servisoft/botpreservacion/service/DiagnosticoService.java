package com.servisoft.botpreservacion.service;

import com.servisoft.botpreservacion.conversion.Conversor;
import com.servisoft.botpreservacion.conversion.FFmpegConversor;
import com.servisoft.botpreservacion.conversion.VeraPdfValidador;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * FASE 1 — Autodiagnostico de conversores (doc §8.1):
 * disponibilidad de cada binario + verificacion del codec jpeg2000 en FFmpeg
 * (obligatorio para video -> MJ2). Alimenta el semaforo del dashboard; si un
 * conversor falla, los tipos que dependen de el se reportan pero no se procesan.
 */
@Service
public class DiagnosticoService {

    private final List<Conversor> conversores;
    private final VeraPdfValidador veraPdf;
    private final FFmpegConversor ffmpeg;

    /** El chequeo jpeg2000 ejecuta el binario: se cachea tras la primera consulta. */
    private volatile Boolean jpeg2000Cache;

    public DiagnosticoService(List<Conversor> conversores, VeraPdfValidador veraPdf,
                              FFmpegConversor ffmpeg) {
        this.conversores = conversores;
        this.veraPdf = veraPdf;
        this.ffmpeg = ffmpeg;
    }

    /** Semaforo de conversores para GET /api/estado (doc §10). */
    public Map<String, Boolean> semaforo() {
        Map<String, Boolean> estado = new LinkedHashMap<>();
        for (Conversor c : conversores) {
            estado.put(c.nombreYVersion(), c.disponible());
        }
        estado.put("veraPDF (embebido)", veraPdf.disponible());
        estado.put("FFmpeg codec jpeg2000 (video -> MJ2)", verificarJpeg2000());
        return estado;
    }

    private boolean verificarJpeg2000() {
        Boolean cache = jpeg2000Cache;
        if (cache == null) {
            cache = ffmpeg.soportaJpeg2000();
            jpeg2000Cache = cache;
        }
        return cache;
    }
}
