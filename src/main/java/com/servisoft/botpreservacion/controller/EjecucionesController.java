package com.servisoft.botpreservacion.controller;

import com.servisoft.botpreservacion.model.RegistroArchivo;
import com.servisoft.botpreservacion.service.RegistroEjecucionService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /api/ejecuciones/{id} — detalle de una ejecucion de esta sesion (doc §10).
 * El historial persistente entre sesiones vive en MERT_AUDI (doc §11.4) y en
 * logs/ejecucion-<id>.jsonl.
 *
 * TODO (pendiente doc §16.5): listar el historial completo desde MERT_AUDI
 * (MODULO='BOT-PRESERVACION', OPCION IN ('INICIO_BARRIDO','FIN_BARRIDO'))
 * cuando el equipo Mercurio confirme la convencion de consulta.
 */
@RestController
@RequestMapping("/api/ejecuciones")
public class EjecucionesController {

    private final RegistroEjecucionService registros;

    public EjecucionesController(RegistroEjecucionService registros) {
        this.registros = registros;
    }

    @GetMapping("/{id}")
    public List<RegistroArchivo> detalle(@PathVariable String id) {
        return registros.registrosDe(id);
    }
}
