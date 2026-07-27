package com.servisoft.botpreservacion.service;

import com.servisoft.botpreservacion.conversion.DetectorTipoService;
import com.servisoft.botpreservacion.filesystem.FileSystemFactory;
import com.servisoft.botpreservacion.filesystem.FileSystemProvider;
import com.servisoft.botpreservacion.model.DocumentoPendiente;
import com.servisoft.botpreservacion.model.ResumenAnalisis;
import com.servisoft.botpreservacion.repository.EnrutamientoImagenRepository;
import com.servisoft.botpreservacion.repository.MertConfigRepository;
import com.servisoft.botpreservacion.repository.PreservacionMetadatosRepository;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * FASE 1 — Analisis / MODO DIAGNOSTICO, 100% solo lectura (doc §4.1 paso 6).
 * Escaneo -> deteccion MIME (Tika) -> matching BD -> exclusiones -> logica de salto.
 * No modifica ningun archivo ni registro.
 */
@Service
public class AnalisisService {

    /** Estados que estan "en manos de CRONOS" y por tanto se saltan (doc §5.2). */
    private static final List<String> ESTADOS_CRONOS = List.of("PENDIENTE", "PROCESANDO", "FALLIDO");

    private final FileSystemFactory fileSystems;
    private final DetectorTipoService detector;
    private final EnrutamientoImagenRepository enrutamiento;
    private final PreservacionMetadatosRepository preservacion;
    private final MertConfigRepository mertConfig;

    private final Map<String, ResumenAnalisis> analisis = new ConcurrentHashMap<>();

    public AnalisisService(FileSystemFactory fileSystems,
                           DetectorTipoService detector,
                           EnrutamientoImagenRepository enrutamiento,
                           PreservacionMetadatosRepository preservacion,
                           MertConfigRepository mertConfig) {
        this.fileSystems = fileSystems;
        this.detector = detector;
        this.enrutamiento = enrutamiento;
        this.preservacion = preservacion;
        this.mertConfig = mertConfig;
    }

    public String iniciarAnalisis(String ruta, String modoAcceso) {
        return iniciarAnalisis(List.of(ruta), modoAcceso);
    }

    /**
     * Analisis MULTI-RUTA: el operador puede seleccionar varias rutas del
     * repositorio (ej. anexos, recibidos, internos) y se analizan en un solo
     * ciclo. En el resumen, rutaAnalizada guarda la lista unida con ';' —
     * el barrido deriva la carpeta preservacion/ de la ruta base de cada archivo.
     */
    public String iniciarAnalisis(List<String> rutas, String modoAcceso) {
        List<String> limpias = rutas == null ? List.of() : rutas.stream()
                .filter(r -> r != null && !r.isBlank()).map(String::trim).toList();
        if (limpias.isEmpty()) {
            throw new IllegalArgumentException("Debe indicar al menos una ruta a analizar");
        }
        String etiqueta = String.join(";", limpias);
        String id = UUID.randomUUID().toString();
        analisis.put(id, new ResumenAnalisis(id, etiqueta, modoAcceso, "EN_CURSO",
                0, 0, 0, 0, 0, 0, 0, List.of(), List.of(), List.of(), List.of(), null));
        // Las rutas elegidas quedan registradas en MERT_CONFIG
        // (patron de filas tipo CARTATEMP). Best-effort: no bloquea el analisis.
        mertConfig.guardarRutaSeleccionada(etiqueta);
        ejecutar(id, limpias, etiqueta, modoAcceso);
        return id;
    }

    @Async
    protected void ejecutar(String id, List<String> rutas, String etiqueta, String modoAcceso) {
        try (FileSystemProvider fs = fileSystems.crear(modoAcceso)) {

            // 1. Escaneo recursivo de TODAS las rutas (excluye preservacion/, doc §5.1)
            List<String> archivos = new java.util.ArrayList<>();
            for (String ruta : rutas) {
                archivos.addAll(fs.escanearArchivos(ruta));
            }

            // 2. Deteccion del MIME real (doc §5.2). En modos remotos, por nombre
            //    (la deteccion por contenido se hace al descargar durante el barrido)
            Map<String, String> mimePorRuta = new HashMap<>();
            boolean esLocal = "local".equalsIgnoreCase(modoAcceso);
            for (String archivo : archivos) {
                mimePorRuta.put(archivo, esLocal
                        ? detector.detectarMime(Path.of(archivo))
                        : detector.detectarMimePorNombre(archivo));
            }

            // 3. Matching contra MERT_ENRUTAMIENTO_IMAGEN + MERT_RUTA_IMAGEN (doc §7).
            //    Se normaliza la ruta COMPLETA porque DESRUTAIMAGEN es absoluta.
            Map<String, String> rutaPorNormalizada = new HashMap<>();
            for (String archivo : archivos) {
                rutaPorNormalizada.put(normalizar(archivo), archivo);
            }
            Map<String, DocumentoPendiente> vinculados =
                    enrutamiento.resolverPorRutas(rutaPorNormalizada, mimePorRuta);
            // Se reportan, no se procesan (doc §5.3); la lista queda para diagnostico
            // (ej. confirmar si genuinamente no tienen registro en Mercurio).
            List<String> noVinculablesLista = archivos.stream()
                    .filter(a -> !vinculados.containsKey(a))
                    .toList();
            int noVinculables = noVinculablesLista.size();

            // Desglose POR RUTA: contadores [total, con, sin, fallidosDef, cola, excluidos, noVinc]
            Map<String, int[]> contadoresPorRuta = new java.util.LinkedHashMap<>();
            for (String ruta : rutas) {
                contadoresPorRuta.put(ruta, new int[7]);
            }
            java.util.function.Function<String, int[]> deRuta = archivo ->
                    contadoresPorRuta.computeIfAbsent(
                            com.servisoft.botpreservacion.util.RutasUtil.rutaBaseDe(archivo, rutas),
                            r -> new int[7]);
            for (String archivo : archivos) {
                int[] c = deRuta.apply(archivo);
                c[0]++;                                        // total
                if (!vinculados.containsKey(archivo)) {
                    c[6]++;                                    // no vinculable
                }
            }

            // 4. Exclusion de plantillas sin firmar (doc §5.3, pendiente §16.4)
            List<DocumentoPendiente> candidatos = new ArrayList<>();
            int excluidos = 0;
            for (DocumentoPendiente doc : vinculados.values()) {
                if (enrutamiento.esPlantillaSinFirmar(doc)) {
                    excluidos++;
                    deRuta.apply(doc.rutaArchivo())[5]++;
                } else {
                    candidatos.add(doc);
                }
            }

            // 5. Logica de salto contra MERT_PRESERVACION_METADATOS (doc §5.2)
            Map<DocumentoPendiente, String> estados = preservacion.consultarEstados(candidatos);
            List<DocumentoPendiente> pendientes = new ArrayList<>();
            List<DocumentoPendiente> reprocesables = new ArrayList<>();
            int conPreservacion = 0;
            int enColaCronos = 0;
            int fallidosDefinitivos = 0;
            for (DocumentoPendiente doc : candidatos) {
                String estado = estados.get(doc);
                int[] c = deRuta.apply(doc.rutaArchivo());
                if (estado == null) {
                    pendientes.add(doc);                       // sin registro -> procesar
                    c[2]++;
                } else if ("EXITOSO".equals(estado) || "NO_REQUERIDA".equals(estado)) {
                    conPreservacion++;                          // saltar: ya preservado
                    c[1]++;
                } else if (ESTADOS_CRONOS.contains(estado)) {
                    enColaCronos++;                             // saltar: propiedad de CRONOS
                    c[4]++;
                } else if ("FALLIDO_DEFINITIVO".equals(estado)) {
                    fallidosDefinitivos++;
                    reprocesables.add(doc);                     // reproceso opt-in
                    c[3]++;
                }
            }

            List<com.servisoft.botpreservacion.model.ResumenRuta> porRuta =
                    contadoresPorRuta.entrySet().stream()
                            .map(e -> new com.servisoft.botpreservacion.model.ResumenRuta(
                                    e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2],
                                    e.getValue()[3], e.getValue()[4], e.getValue()[5], e.getValue()[6]))
                            .toList();

            analisis.put(id, new ResumenAnalisis(id, etiqueta, modoAcceso, "FINALIZADO",
                    archivos.size(), conPreservacion, pendientes.size(),
                    fallidosDefinitivos, enColaCronos, excluidos, noVinculables,
                    List.copyOf(pendientes), List.copyOf(reprocesables), porRuta,
                    noVinculablesLista, null));
        } catch (Exception e) {
            ResumenAnalisis previo = analisis.get(id);
            analisis.put(id, new ResumenAnalisis(id, etiqueta, modoAcceso, "ERROR",
                    0, 0, 0, 0, 0, 0, 0, List.of(), List.of(), List.of(), List.of(),
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    public ResumenAnalisis obtener(String id) {
        ResumenAnalisis r = analisis.get(id);
        if (r == null) {
            throw new IllegalArgumentException("Analisis no encontrado: " + id);
        }
        return r;
    }

    /**
     * Normalizacion para el matching (doc §7): ruta COMPLETA con separadores '/'
     * y en minusculas (Windows no distingue mayusculas). Debe coincidir con la
     * normalizacion aplicada a DESRUTAIMAGEN en el SQL del repositorio.
     */
    static String normalizar(String rutaArchivo) {
        return rutaArchivo.replace('\\', '/').toLowerCase();
    }
}
