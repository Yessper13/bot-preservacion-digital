package com.servisoft.botpreservacion.controller;

import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.config.ConexionBdService;
import com.servisoft.botpreservacion.service.DiagnosticoService;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /api/estado — estado general (doc §10): BD configurada, semaforo de
 * conversores, SO detectado, version, programacion activa.
 */
@RestController
@RequestMapping("/api")
public class EstadoController {

    private final BotConfigService config;
    private final ConexionBdService bd;
    private final DiagnosticoService diagnostico;

    public EstadoController(BotConfigService config, ConexionBdService bd,
                            DiagnosticoService diagnostico) {
        this.config = config;
        this.bd = bd;
        this.diagnostico = diagnostico;
    }

    @GetMapping("/estado")
    public Map<String, Object> estado() {
        return Map.of(
                "version", "1.0.0",
                "so", System.getProperty("os.name"),
                "bdConfigurada", config.bdConfigurada(),
                "bdDisponible", config.bdConfigurada() && bd.disponible(),
                "motorBd", config.get("bd.motor", "oracle"),
                "conversores", diagnostico.semaforo(),
                "modoAcceso", config.get("archivos.modo", "local"),
                "programacionActiva", Boolean.parseBoolean(config.get("programacion.activa", "false")));
    }
}
