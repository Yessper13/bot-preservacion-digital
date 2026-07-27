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

    public List<RegistroArchivo> registrosDe(String idEjecucion) {
        return porEjecucion.getOrDefault(idEjecucion, List.of());
    }

    public Instant inicioDe(String idEjecucion) {
        return inicioEjecucion.get(idEjecucion);
    }

    public Instant finDe(String idEjecucion) {
        return finEjecucion.get(idEjecucion);
    }
}
