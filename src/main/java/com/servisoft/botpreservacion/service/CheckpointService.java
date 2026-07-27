package com.servisoft.botpreservacion.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.servisoft.botpreservacion.config.RutasAplicacion;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/**
 * FASE 1 — Control de progreso para reanudacion (doc §11.1).
 * checkpoint/<id-ejecucion>.json actualizado tras cada archivo procesado.
 * Ante fallo/corte, la siguiente ejecucion retoma desde el ultimo archivo exitoso;
 * la logica de salto (doc §5.2) actua como segunda barrera.
 *
 * Modelo por CONJUNTO de rutas completadas (no por posicion secuencial): el
 * barrido procesa varios documentos EN PARALELO (barrido.hilos), que pueden
 * terminar en cualquier orden, asi que "todo lo anterior a la posicion N esta
 * hecho" ya no es valido. El campo "posicion" legacy se conserva solo para
 * migrar checkpoints escritos por versiones anteriores (barrido secuencial).
 */
@Service
public class CheckpointService {

    /** Contenido del checkpoint (doc §11.1). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Checkpoint(
            String idEjecucion,
            String rutaRaiz,
            Set<String> completados,   // rutas de archivo ya procesadas (cualquier orden)
            int posicion,              // LEGACY: solo para migrar checkpoints antiguos
            int exitosos,
            int fallidos,
            int omitidos,
            boolean finalizado) {
    }

    private final RutasAplicacion rutas;
    private final ObjectMapper json = new ObjectMapper();

    public CheckpointService(RutasAplicacion rutas) {
        this.rutas = rutas;
    }

    public void guardar(Checkpoint checkpoint) {
        try {
            Files.createDirectories(rutas.directorioCheckpoint());
            json.writeValue(archivo(checkpoint.idEjecucion()).toFile(), checkpoint);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo guardar el checkpoint", e);
        }
    }

    /** Checkpoint no finalizado mas reciente para esa ruta, o null si no hay. */
    public Checkpoint cargarPendiente(String rutaRaiz) {
        Encontrado e = buscarPendiente(rutaRaiz);
        return e == null ? null : e.checkpoint();
    }

    /**
     * Informacion resumida del checkpoint pendiente para esa ruta (si existe),
     * pensada para que el OPERADOR decida explicitamente si reanudar o iniciar
     * desde cero (doc: correccion tras incidente de reanudacion silenciosa —
     * ver ADVERTENCIA en iniciarBarrido/BarridoService).
     */
    public InfoPendiente infoPendiente(String rutaRaiz) {
        Encontrado e = buscarPendiente(rutaRaiz);
        if (e == null) {
            return null;
        }
        Checkpoint c = e.checkpoint();
        int procesados = c.completados() != null ? c.completados().size() : c.posicion();
        return new InfoPendiente(c.idEjecucion(), procesados, c.exitosos(), c.fallidos(), c.omitidos(),
                Instant.ofEpochMilli(e.archivo().toFile().lastModified()));
    }

    public record InfoPendiente(String idEjecucion, int procesados, int exitosos, int fallidos,
                                int omitidos, Instant guardadoEn) {
    }

    private record Encontrado(Path archivo, Checkpoint checkpoint) {
    }

    private Encontrado buscarPendiente(String rutaRaiz) {
        Path carpeta = rutas.directorioCheckpoint();
        if (!Files.isDirectory(carpeta)) {
            return null;
        }
        try (Stream<Path> archivos = Files.list(carpeta)) {
            return archivos
                    .filter(p -> p.toString().endsWith(".json"))
                    .sorted(Comparator.comparing(p -> p.toFile().lastModified(),
                            Comparator.reverseOrder()))
                    .map(p -> new Encontrado(p, leerSilencioso(p)))
                    .filter(e -> e.checkpoint() != null && !e.checkpoint().finalizado()
                            && e.checkpoint().rutaRaiz().equals(rutaRaiz))
                    .findFirst()
                    .orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Descarta (archiva) un checkpoint no finalizado para que deje de
     * reutilizarse automaticamente — sin borrar su evidencia historica.
     */
    public void descartar(String idEjecucion) {
        Checkpoint c = buscarPorId(idEjecucion);
        if (c != null && !c.finalizado()) {
            marcarFinalizado(c);
        }
    }

    public void marcarFinalizado(Checkpoint checkpoint) {
        guardar(new Checkpoint(checkpoint.idEjecucion(), checkpoint.rutaRaiz(),
                checkpoint.completados(), checkpoint.posicion(), checkpoint.exitosos(),
                checkpoint.fallidos(), checkpoint.omitidos(), true));
    }

    /**
     * Conjunto de rutas ya completadas segun el checkpoint, migrando el formato
     * LEGACY (posicion secuencial) si el checkpoint es de una version anterior:
     * los primeros N archivos del listado ordenado (mismo orden estable que
     * usaba el barrido secuencial) se consideran completados.
     */
    public Set<String> completadosDe(Checkpoint checkpoint,
                                      java.util.List<String> listadoOrdenado) {
        if (checkpoint == null) {
            return new LinkedHashSet<>();
        }
        if (checkpoint.completados() != null && !checkpoint.completados().isEmpty()) {
            return new LinkedHashSet<>(checkpoint.completados());
        }
        if (checkpoint.posicion() > 0) {
            return listadoOrdenado.stream()
                    .limit(checkpoint.posicion())
                    .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        }
        return new LinkedHashSet<>();
    }

    /**
     * Checkpoint de una ejecucion puntual por su id, o null si no existe
     * (usado para enriquecer el historial cuando una ejecucion no llego a
     * escribir su evento FIN_BARRIDO en MERT_AUDI, p. ej. por una caida).
     */
    public Checkpoint buscarPorId(String idEjecucion) {
        Path archivo = archivo(idEjecucion);
        return Files.exists(archivo) ? leerSilencioso(archivo) : null;
    }

    private Checkpoint leerSilencioso(Path p) {
        try {
            return json.readValue(p.toFile(), Checkpoint.class);
        } catch (IOException e) {
            return null;
        }
    }

    private Path archivo(String idEjecucion) {
        return rutas.directorioCheckpoint().resolve(idEjecucion + ".json");
    }
}
