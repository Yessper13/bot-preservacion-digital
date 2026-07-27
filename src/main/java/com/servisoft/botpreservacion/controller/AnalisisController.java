package com.servisoft.botpreservacion.controller;

import com.servisoft.botpreservacion.model.ResumenAnalisis;
import com.servisoft.botpreservacion.service.AnalisisService;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * POST /api/analisis        — lanza el analisis/diagnostico (asincrono, solo lectura)
 * GET  /api/analisis/{id}   — resultado: totales, faltantes, no vinculables, excluidos
 * (doc §10)
 */
@RestController
@RequestMapping("/api/analisis")
public class AnalisisController {

    private final AnalisisService analisis;

    public AnalisisController(AnalisisService analisis) {
        this.analisis = analisis;
    }

    /**
     * Acepta una o VARIAS rutas:
     *   { "rutas": ["/repo/anexos", "/repo/recibidos"], "modo": "sftp" }
     *   { "ruta": "/repo/anexos", "modo": "local" }   (compatibilidad)
     */
    @PostMapping
    public Map<String, String> iniciar(@RequestBody Map<String, Object> datos) {
        java.util.List<String> rutas = new java.util.ArrayList<>();
        if (datos.get("rutas") instanceof java.util.List<?> lista) {
            lista.forEach(r -> rutas.add(String.valueOf(r)));
        }
        if (rutas.isEmpty() && datos.get("ruta") != null) {
            for (String r : String.valueOf(datos.get("ruta")).split(";")) {
                rutas.add(r);
            }
        }
        String id = analisis.iniciarAnalisis(rutas,
                String.valueOf(datos.getOrDefault("modo", "local")));
        return Map.of("idAnalisis", id);
    }

    @GetMapping("/{id}")
    public ResumenAnalisis obtener(@PathVariable String id) {
        return analisis.obtener(id);
    }
}
