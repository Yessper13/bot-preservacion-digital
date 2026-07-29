package com.servisoft.botpreservacion.service;

import com.servisoft.botpreservacion.conversion.Conversor;
import com.servisoft.botpreservacion.conversion.VeraPdfValidador;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * FASE 1 — Autodiagnostico de conversores (doc §8.1): disponibilidad de cada
 * binario. Alimenta el semaforo del dashboard; si un conversor falla, los
 * tipos que dependen de el se reportan pero no se procesan.
 */
@Service
public class DiagnosticoService {

    private static final Logger log = LoggerFactory.getLogger(DiagnosticoService.class);

    private final List<Conversor> conversores;
    private final VeraPdfValidador veraPdf;

    public DiagnosticoService(List<Conversor> conversores, VeraPdfValidador veraPdf) {
        this.conversores = conversores;
        this.veraPdf = veraPdf;
    }

    /** Semaforo de conversores para GET /api/estado (doc §10). */
    public Map<String, Boolean> semaforo() {
        Map<String, Boolean> estado = new LinkedHashMap<>();
        for (Conversor c : conversores) {
            estado.put(c.nombreYVersion(), c.disponible());
        }
        estado.put("veraPDF (embebido)", veraPdf.disponible());
        return estado;
    }

    /**
     * Aviso en consola al terminar de arrancar (doc: los binarios de
     * conversores/ NO se versionan por tamano, ver conversores/LEEME.txt —
     * quien clona el repo o despliega de cero facilmente lo pasa por alto).
     * La app SI arranca igual sin ellos (queda usable para configurar BD/FTP),
     * pero se deja bien visible en la consola de start.bat qué falta.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void avisarConversoresFaltantesAlIniciar() {
        Map<String, Boolean> estado = semaforo();
        List<String> faltantes = estado.entrySet().stream()
                .filter(e -> !e.getValue())
                .map(Map.Entry::getKey)
                .toList();
        if (faltantes.isEmpty()) {
            log.info("Conversores embebidos: todos listos ({}/{})", estado.size(), estado.size());
            return;
        }
        log.warn("=================================================================");
        log.warn(" ATENCION: aun debe configurar los conversores antes de usar el Bot");
        log.warn("=================================================================");
        faltantes.forEach(nombre -> log.warn("  - NO DISPONIBLE: {}", nombre));
        log.warn("Coloque los binarios en conversores/win|linux/ (ver conversores/LEEME.txt)");
        log.warn("y reinicie el Bot (detener con stop.bat, luego start.bat de nuevo).");
        log.warn("Mientras tanto, el Bot funciona igual para configurar BD/FTP/SFTP, pero");
        log.warn("los tipos de archivo de los conversores faltantes no se podran procesar.");
        log.warn("=================================================================");
    }
}
