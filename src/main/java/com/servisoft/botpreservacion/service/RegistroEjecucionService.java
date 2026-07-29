package com.servisoft.botpreservacion.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.servisoft.botpreservacion.config.RutasAplicacion;
import com.servisoft.botpreservacion.model.RegistroArchivo;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.stereotype.Service;

/**
 * FASE 1 — Log de ejecucion inmutable (doc §11.2): append-only en
 * logs/ejecucion-<id>.jsonl, una linea JSON por accion. Ningun rol lo modifica
 * desde la aplicacion; solo lectura/exportacion. Mantiene ademas los registros
 * en memoria para el informe y el progreso.
 */
@Service
public class RegistroEjecucionService {

    private final RutasAplicacion rutas;
    private final ObjectMapper json;
    private final Map<String, List<RegistroArchivo>> porEjecucion = new ConcurrentHashMap<>();
    private final Map<String, Instant> inicioEjecucion = new ConcurrentHashMap<>();
    private final Map<String, Instant> finEjecucion = new ConcurrentHashMap<>();

    public RegistroEjecucionService(RutasAplicacion rutas) {
        this.rutas = rutas;
        this.json = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    public void iniciarEjecucion(String idEjecucion) {
        inicioEjecucion.put(idEjecucion, Instant.now());
        porEjecucion.put(idEjecucion, new CopyOnWriteArrayList<>());
    }

    public void finalizarEjecucion(String idEjecucion) {
        finEjecucion.put(idEjecucion, Instant.now());
    }

    public synchronized void registrar(RegistroArchivo registro) {
        porEjecucion.computeIfAbsent(registro.idEjecucion(),
                k -> new CopyOnWriteArrayList<>()).add(registro);
        try {
            Path carpeta = rutas.directorioBase().resolve("logs");
            Files.createDirectories(carpeta);
            Path archivo = carpeta.resolve("ejecucion-" + registro.idEjecucion() + ".jsonl");
            Files.writeString(archivo, json.writeValueAsString(registro) + System.lineSeparator(),
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND); // append-only (doc §11.2)
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo escribir el log de ejecucion", e);
        }
    }

    /**
     * Detalle fila-a-fila de la ejecucion. Si ya no esta en memoria (el bot se
     * reinicio desde que corrio), se reconstruye leyendo logs/ejecucion-<id>.jsonl:
     * es la unica fuente persistente del detalle (doc §11.2; el resumen/estado
     * persiste aparte en MERT_AUDI, ver HistorialEjecucionesService).
     */
    public List<RegistroArchivo> registrosDe(String idEjecucion) {
        List<RegistroArchivo> enMemoria = porEjecucion.get(idEjecucion);
        return enMemoria != null ? enMemoria : leerDesdeDisco(idEjecucion);
    }

    public Instant inicioDe(String idEjecucion) {
        return inicioEjecucion.get(idEjecucion);
    }

    public Instant finDe(String idEjecucion) {
        return finEjecucion.get(idEjecucion);
    }

    private List<RegistroArchivo> leerDesdeDisco(String idEjecucion) {
        Path archivo = rutas.directorioBase().resolve("logs")
                .resolve("ejecucion-" + idEjecucion + ".jsonl");
        if (!Files.exists(archivo)) {
            return List.of();
        }
        try {
            List<RegistroArchivo> registros = new ArrayList<>();
            for (String linea : Files.readAllLines(archivo, StandardCharsets.UTF_8)) {
                if (!linea.isBlank()) {
                    registros.add(json.readValue(linea, RegistroArchivo.class));
                }
            }
            return registros;
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo leer el log de ejecucion " + idEjecucion, e);
        }
    }
}
