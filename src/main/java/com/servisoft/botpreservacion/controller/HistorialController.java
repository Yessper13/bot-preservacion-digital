package com.servisoft.botpreservacion.controller;

import com.servisoft.botpreservacion.model.HistorialEjecucion;
import com.servisoft.botpreservacion.service.HistorialEjecucionesService;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /api/historial        — lista de ejecuciones (programadas o manuales)
 * GET /api/historial/excel  — descarga del historial en Excel
 */
@RestController
@RequestMapping("/api/historial")
public class HistorialController {

    private final HistorialEjecucionesService historial;

    public HistorialController(HistorialEjecucionesService historial) {
        this.historial = historial;
    }

    @GetMapping
    public List<HistorialEjecucion> listar() {
        return historial.listar();
    }

    @GetMapping("/excel")
    public ResponseEntity<byte[]> excel() {
        byte[] contenido = historial.generarExcel();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=historial-ejecuciones.xlsx")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(contenido);
    }
}
