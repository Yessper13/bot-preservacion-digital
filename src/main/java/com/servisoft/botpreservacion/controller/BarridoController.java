package com.servisoft.botpreservacion.controller;

import com.servisoft.botpreservacion.model.HistorialEjecucion;
import com.servisoft.botpreservacion.model.InformeBarrido;
import com.servisoft.botpreservacion.model.ProgresoBarrido;
import com.servisoft.botpreservacion.service.BarridoService;
import com.servisoft.botpreservacion.service.CheckpointService;
import com.servisoft.botpreservacion.service.HistorialEjecucionesService;
import com.servisoft.botpreservacion.service.InformeService;
import com.servisoft.botpreservacion.service.RegistroEjecucionService;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * POST /api/barrido                 — inicia el barrido sobre un analisis confirmado
 * GET  /api/barrido/{id}/progreso   — progreso en tiempo real
 * POST /api/barrido/{id}/detener    — detencion ordenada
 * GET  /api/barrido/{id}/informe    — informe consolidado (para mostrar en pantalla)
 * GET  /api/barrido/{id}/reporte    — descarga del informe, UNICAMENTE en Excel
 * (doc §10)
 */
@RestController
@RequestMapping("/api/barrido")
public class BarridoController {

    private final BarridoService barrido;
    private final InformeService informes;
    private final CheckpointService checkpoints;
    private final RegistroEjecucionService registros;
    private final HistorialEjecucionesService historial;

    public BarridoController(BarridoService barrido, InformeService informes, CheckpointService checkpoints,
                             RegistroEjecucionService registros, HistorialEjecucionesService historial) {
        this.barrido = barrido;
        this.informes = informes;
        this.checkpoints = checkpoints;
        this.registros = registros;
        this.historial = historial;
    }

    @PostMapping
    public Map<String, String> iniciar(@RequestBody Map<String, Object> datos) {
        String id = barrido.iniciarBarrido(
                (String) datos.get("idAnalisis"),
                Boolean.TRUE.equals(datos.get("incluirFallidosDefinitivos")), // opt-in doc §5.2
                datos.get("limiteArchivos") == null ? 0 : ((Number) datos.get("limiteArchivos")).intValue(),
                Boolean.TRUE.equals(datos.get("ignorarCheckpointPrevio")));
        return Map.of("idBarrido", id);
    }

    /**
     * GET /api/barrido/checkpoint-pendiente?ruta=... — informa si hay un
     * progreso previo sin finalizar para esa ruta EXACTA, para que el
     * operador decida explícitamente si reanudarlo o descartarlo antes de
     * iniciar el barrido (doc: incidente de reanudación silenciosa).
     */
    @GetMapping("/checkpoint-pendiente")
    public Map<String, Object> checkpointPendiente(@RequestParam String ruta) {
        CheckpointService.InfoPendiente info = checkpoints.infoPendiente(ruta);
        return info == null ? Map.of("hay", false) : Map.of("hay", true, "info", info);
    }

    /** GET /api/barrido/activo — barrido en curso (para el indicador global del frontend). */
    @GetMapping("/activo")
    public Map<String, Object> activo() {
        ProgresoBarrido p = barrido.barridoEnCurso();
        return p == null ? Map.of("activo", false) : Map.of("activo", true, "progreso", p);
    }

    @GetMapping("/{id}/progreso")
    public ProgresoBarrido progreso(@PathVariable String id) {
        return barrido.progreso(id);
    }

    @PostMapping("/{id}/detener")
    public Map<String, Object> detener(@PathVariable String id) {
        barrido.detener(id);
        return Map.of("ok", true);
    }

    /**
     * Informe consolidado (totales + detalle) para mostrarlo en pantalla — tanto
     * del barrido recien terminado como de cualquier ejecucion pasada del
     * historial (doc: click en una fila de Historial). Si ya no esta en memoria
     * (el bot se reinicio desde que corrio), el resumen/estado se recupera del
     * historial persistente (MERT_AUDI); el detalle fila-a-fila lo reconstruye
     * InformeService leyendo el log JSONL en disco.
     */
    @GetMapping("/{id}/informe")
    public InformeBarrido informe(@PathVariable String id) {
        try {
            ProgresoBarrido p = barrido.progreso(id);
            return informes.obtenerInforme(id, p.estado(), registros.inicioDe(id), registros.finDe(id),
                    p.totales(), p.procesados(), p.exitosos(), p.fallidos(), p.omitidos());
        } catch (IllegalArgumentException e) {
            HistorialEjecucion h = historial.obtener(id);
            int totales = h.totalRecorridos() != null ? h.totalRecorridos() : h.procesados();
            return informes.obtenerInforme(id, h.estado(), h.inicio(), h.fin(),
                    totales, h.procesados(), h.exitosos(), h.fallidos(), h.omitidos());
        }
    }

    /** Descarga del informe — UNICAMENTE en Excel (formato unico solicitado por el cliente). */
    @GetMapping("/{id}/reporte")
    public ResponseEntity<byte[]> reporte(@PathVariable String id) {
        byte[] contenido = informes.generarExcel(id);
        String nombre = "informe-barrido-" + id + ".xlsx";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + nombre)
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(contenido);
    }
}
