package com.servisoft.botpreservacion.controller;

import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.repository.MertConfigRepository;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET/POST /api/programacion — modo programado (doc §4.2, §10):
 * cron, rutas, limites y canal de notificacion, administrables desde el frontend
 * sin intervencion del equipo de desarrollo (doc §12).
 */
@RestController
@RequestMapping("/api/programacion")
public class ProgramacionController {

    private final BotConfigService config;
    private final MertConfigRepository mertConfig;

    public ProgramacionController(BotConfigService config, MertConfigRepository mertConfig) {
        this.config = config;
        this.mertConfig = mertConfig;
    }

    @GetMapping
    public Map<String, Object> consultar() {
        return Map.of(
                "activa", Boolean.parseBoolean(config.get("programacion.activa", "false")),
                "tipo", config.get("programacion.tipo", "diario"),
                "fecha", config.get("programacion.fecha", ""),
                "hora", config.get("programacion.hora", "22:00"),
                "dias", config.get("programacion.dias", ""),
                "rutas", config.get("programacion.rutas", ""),
                "limiteArchivos", config.getInt("barrido.max-archivos-ejecucion", 0),
                "hilos", config.getInt("barrido.hilos", 2),
                "destinatarios", config.get("notificacion.destinatarios", ""));
    }

    @PostMapping
    public Map<String, Object> guardar(@RequestBody Map<String, String> datos) {
        datos.forEach((clave, valor) -> {
            switch (clave) {
                case "activa" -> config.set("programacion.activa", valor);
                case "tipo" -> config.set("programacion.tipo", valor);   // una-vez | diario | semanal
                case "fecha" -> config.set("programacion.fecha", valor); // calendario (una-vez)
                case "hora" -> config.set("programacion.hora", valor);   // HH:mm
                case "dias" -> config.set("programacion.dias", valor);   // ISO 1..7 (semanal)
                case "rutas" -> {
                    config.set("programacion.rutas", valor);
                    // La ruta seleccionada tambien queda registrada en MERT_CONFIG
                    mertConfig.guardarRutaSeleccionada(valor);
                }
                case "limiteArchivos" -> config.set("barrido.max-archivos-ejecucion", valor);
                case "hilos" -> config.set("barrido.hilos", valor);
                case "destinatarios" -> config.set("notificacion.destinatarios", valor);
                default -> { /* clave no reconocida: se ignora */ }
            }
        });
        config.guardar();
        return Map.of("ok", true);
    }
}
