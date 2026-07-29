package com.servisoft.botpreservacion.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.conversion.AlmacenCorreoProcessor;
import com.servisoft.botpreservacion.conversion.ContenedorProcessor;
import com.servisoft.botpreservacion.conversion.Conversor;
import com.servisoft.botpreservacion.conversion.DetectorTipoService;
import com.servisoft.botpreservacion.conversion.PdfFirmaService;
import com.servisoft.botpreservacion.filesystem.FileSystemFactory;
import com.servisoft.botpreservacion.filesystem.FileSystemProvider;
import com.servisoft.botpreservacion.model.DocumentoPendiente;
import com.servisoft.botpreservacion.model.ProgresoBarrido;
import com.servisoft.botpreservacion.model.RegistroArchivo;
import com.servisoft.botpreservacion.model.ResultadoConversion;
import com.servisoft.botpreservacion.model.ResumenAnalisis;
import com.servisoft.botpreservacion.repository.AudiRepository;
import com.servisoft.botpreservacion.repository.PreservacionMetadatosRepository;
import com.servisoft.botpreservacion.util.HashUtil;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * FASE 1 — Orquestacion del barrido (doc §4.1 paso 7, §5):
 * regla de firma digital (un PDF firmado no se procesa) -> ya-preservado
 * (doc §5.2) -> carpeta preservacion/ (original intacto) -> conversor por
 * MIME -> escritura atomica con verificacion SHA-256 -> registro final en
 * BD -> checkpoint -> auditoria -> informe. Con detencion ordenada y limite
 * de archivos (doc §11.5).
 */
@Service
public class BarridoService {

    private static final Logger log = LoggerFactory.getLogger(BarridoService.class);

    private final FileSystemFactory fileSystems;
    private final List<Conversor> conversores;              // en @Order (doc §8.2)
    private final DetectorTipoService detector;
    private final PdfFirmaService firmaPdf;
    private final ContenedorProcessor contenedores;         // fase 2: ZIP/GZIP/RAR
    private final AlmacenCorreoProcessor almacenesCorreo;   // fase 2: PST/OST/MBOX
    private final PreservacionMetadatosRepository preservacion;
    private final AudiRepository auditoria;
    private final CheckpointService checkpoints;
    private final RegistroEjecucionService registros;
    private final InformeService informes;
    private final AnalisisService analisisService;
    private final BotConfigService config;

    private final Map<String, ProgresoBarrido> progresos = new ConcurrentHashMap<>();
    private final Map<String, AtomicBoolean> banderasDetencion = new ConcurrentHashMap<>();
    private final ObjectMapper json = new ObjectMapper();

    public BarridoService(FileSystemFactory fileSystems,
                          List<Conversor> conversores,
                          DetectorTipoService detector,
                          PdfFirmaService firmaPdf,
                          ContenedorProcessor contenedores,
                          AlmacenCorreoProcessor almacenesCorreo,
                          PreservacionMetadatosRepository preservacion,
                          AudiRepository auditoria,
                          CheckpointService checkpoints,
                          RegistroEjecucionService registros,
                          InformeService informes,
                          AnalisisService analisisService,
                          BotConfigService config) {
        this.fileSystems = fileSystems;
        this.conversores = conversores;
        this.detector = detector;
        this.firmaPdf = firmaPdf;
        this.contenedores = contenedores;
        this.almacenesCorreo = almacenesCorreo;
        this.preservacion = preservacion;
        this.auditoria = auditoria;
        this.checkpoints = checkpoints;
        this.registros = registros;
        this.informes = informes;
        this.analisisService = analisisService;
        this.config = config;
    }

    public String iniciarBarrido(String idAnalisis, boolean incluirFallidosDefinitivos, int limiteArchivos) {
        return iniciarBarrido(idAnalisis, incluirFallidosDefinitivos, limiteArchivos, false);
    }

    /**
     * @param ignorarCheckpointPrevio si es true, cualquier checkpoint no finalizado
     *        que coincida con esta ruta se DESCARTA (se archiva) y la ejecucion
     *        arranca desde cero, sin marcar nada como "ya completado" de antemano.
     *        CRITICO (doc: incidente de reanudacion silenciosa) — un checkpoint no
     *        finalizado puede venir de un intento COMPLETAMENTE distinto e interrumpido
     *        hace horas/dias sobre la misma ruta (una prueba, un reinicio manual…),
     *        no necesariamente de ESTA ejecucion. Reanudar a ciegas puede dar por
     *        "hecho" documentos que en realidad nunca se tocaron. Las ejecuciones
     *        PROGRAMADAS (sin operador presente) siempre pasan true aqui: para un
     *        barrido no supervisado es preferible reprocesar de mas (seguro, la
     *        base de datos evita duplicados) a saltarse documentos en silencio.
     */
    public String iniciarBarrido(String idAnalisis, boolean incluirFallidosDefinitivos,
                                 int limiteArchivos, boolean ignorarCheckpointPrevio) {
        if (barridoEnCurso() != null) {
            throw new IllegalStateException(
                    "Ya hay un barrido en curso. Espere a que termine o detengalo antes de iniciar otro.");
        }
        ResumenAnalisis resumen = analisisService.obtener(idAnalisis);
        if (!"FINALIZADO".equals(resumen.estado())) {
            throw new IllegalStateException("El analisis " + idAnalisis + " no esta finalizado");
        }
        String id = UUID.randomUUID().toString();
        progresos.put(id, new ProgresoBarrido(id, "EN_CURSO", 0, 0, 0, 0, 0, null));
        banderasDetencion.put(id, new AtomicBoolean(false));
        ejecutar(id, resumen, incluirFallidosDefinitivos, limiteArchivos, ignorarCheckpointPrevio);
        return id;
    }

    @Async
    protected void ejecutar(String idBarrido, ResumenAnalisis resumen,
                            boolean incluirFallidosDefinitivos, int limiteArchivos,
                            boolean ignorarCheckpointPrevio) {
        registros.iniciarEjecucion(idBarrido);
        auditoria.registrarEvento(AudiRepository.Evento.INICIO_BARRIDO, "EJECUCION",
                idBarrido, null, null, jsonInicio(resumen));

        // Lista de trabajo: pendientes + reprocesables si el operador lo pidio (doc §5.2)
        List<DocumentoPendiente> trabajo = new ArrayList<>(resumen.pendientes());
        List<DocumentoPendiente> reprocesables =
                incluirFallidosDefinitivos ? resumen.reprocesables() : List.of();
        trabajo.addAll(reprocesables);
        trabajo.sort(java.util.Comparator.comparing(DocumentoPendiente::rutaArchivo));

        // Reanudacion desde checkpoint (doc §11.1): conjunto de rutas ya completadas
        // (migra automaticamente checkpoints antiguos de formato secuencial).
        // Si el operador (o el ciclo programado) pidio ignorar el progreso previo,
        // se DESCARTA aqui: no se reutiliza ni se resta credito a "ya completado".
        CheckpointService.Checkpoint previo = checkpoints.cargarPendiente(resumen.rutaAnalizada());
        if (previo != null && ignorarCheckpointPrevio) {
            checkpoints.descartar(previo.idEjecucion());
            previo = null;
        }
        Set<String> completados = ConcurrentHashMap.newKeySet();
        completados.addAll(checkpoints.completadosDe(previo,
                trabajo.stream().map(DocumentoPendiente::rutaArchivo).toList()));
        List<DocumentoPendiente> pendientesReales = trabajo.stream()
                .filter(d -> !completados.contains(d.rutaArchivo()))
                .toList();

        // Limite de archivos por ejecucion (doc §11.5): 0 o negativo = sin limite
        int limite = limiteArchivos > 0 ? limiteArchivos
                : config.getInt("barrido.max-archivos-ejecucion", 0);
        List<DocumentoPendiente> aProcesar = limite > 0 && limite < pendientesReales.size()
                ? pendientesReales.subList(0, limite) : pendientesReales;

        AtomicInteger exitosos = new AtomicInteger(previo == null ? 0 : previo.exitosos());
        AtomicInteger fallidos = new AtomicInteger(previo == null ? 0 : previo.fallidos());
        AtomicInteger omitidos = new AtomicInteger(previo == null ? 0 : previo.omitidos());
        AtomicInteger procesados = new AtomicInteger(0);
        AtomicBoolean detener = banderasDetencion.get(idBarrido);
        Set<String> enCurso = ConcurrentHashMap.newKeySet();

        // Analisis MULTI-RUTA: rutaAnalizada guarda la lista unida con ';'.
        // Cada ruta base tiene SU PROPIA carpeta preservacion/ (se crea perezosamente).
        List<String> rutasBase = java.util.Arrays.stream(resumen.rutaAnalizada().split(";"))
                .map(String::trim).filter(r -> !r.isEmpty()).toList();
        Map<String, String> carpetasPreservacion = new ConcurrentHashMap<>();

        // PARALELISMO (barrido.hilos, minimo 1): cada hilo obtiene su PROPIA conexion
        // al repositorio (critico en FTP/SFTP, cuyas sesiones no son seguras para
        // uso concurrente). Antes de repartir trabajo se hace una verificacion de
        // conectividad sincrona, para fallar rapido si el repositorio no es alcanzable
        // en vez de que cada archivo falle uno por uno.
        int hilos = Math.max(1, config.getInt("barrido.hilos", 2));
        try (FileSystemProvider verificacion = fileSystems.crear(resumen.modoAcceso())) {
            // conexion de prueba: se descarta, cada hilo del pool abre la suya propia
        } catch (Exception e) {
            log.error("No se pudo conectar al repositorio para el barrido {}", idBarrido, e);
            terminar(idBarrido, "ERROR", trabajo.size(), 0, exitosos.get(), fallidos.get(), omitidos.get());
            return;
        }
        List<FileSystemProvider> conexiones = new ArrayList<>();
        ThreadLocal<FileSystemProvider> fsPorHilo = ThreadLocal.withInitial(() -> {
            FileSystemProvider nueva = fileSystems.crear(resumen.modoAcceso());
            synchronized (conexiones) {
                conexiones.add(nueva);
            }
            return nueva;
        });

        ExecutorService pool = Executors.newFixedThreadPool(hilos);
        try {
            for (DocumentoPendiente doc : aProcesar) {
                pool.submit(() -> {
                    if (detener.get()) {
                        return; // detencion ordenada: no se inician archivos nuevos (doc §10)
                    }
                    boolean esReproceso = reprocesables.contains(doc);
                    enCurso.add(doc.rutaArchivo());
                    actualizarProgreso(idBarrido, aProcesar.size(), procesados.get(),
                            exitosos.get(), fallidos.get(), omitidos.get(), enCurso);
                    try {
                        FileSystemProvider fs = fsPorHilo.get();
                        String carpetaPreservacion = carpetasPreservacion.computeIfAbsent(
                                rutaBaseDe(doc.rutaArchivo(), rutasBase), fs::asegurarCarpetaPreservacion);
                        procesarUno(idBarrido, fs, carpetaPreservacion, doc, esReproceso,
                                exitosos, fallidos, omitidos);
                    } finally {
                        enCurso.remove(doc.rutaArchivo());
                        completados.add(doc.rutaArchivo());
                        procesados.incrementAndGet();
                        checkpoints.guardar(new CheckpointService.Checkpoint(idBarrido,
                                resumen.rutaAnalizada(), Set.copyOf(completados), completados.size(),
                                exitosos.get(), fallidos.get(), omitidos.get(), false));
                        actualizarProgreso(idBarrido, aProcesar.size(), procesados.get(),
                                exitosos.get(), fallidos.get(), omitidos.get(), enCurso);
                    }
                });
            }
            pool.shutdown();
            // El barrido corre en su propio hilo @Async: esperar aqui no bloquea la API.
            if (!pool.awaitTermination(72, TimeUnit.HOURS)) {
                pool.shutdownNow();
            }

            boolean completo = !detener.get() && completados.size() >= trabajo.size();
            if (completo) {
                checkpoints.marcarFinalizado(new CheckpointService.Checkpoint(idBarrido,
                        resumen.rutaAnalizada(), Set.copyOf(completados), completados.size(),
                        exitosos.get(), fallidos.get(), omitidos.get(), true));
            }
            terminar(idBarrido, detener.get() ? "DETENIDO" : "FINALIZADO",
                    trabajo.size(), procesados.get(), exitosos.get(), fallidos.get(), omitidos.get());
        } catch (Exception e) {
            log.error("Error critico en el barrido {}", idBarrido, e);
            terminar(idBarrido, "ERROR", trabajo.size(), procesados.get(),
                    exitosos.get(), fallidos.get(), omitidos.get());
        } finally {
            pool.shutdownNow();
            for (FileSystemProvider fs : conexiones) {
                try {
                    fs.close();
                } catch (Exception ignorada) {
                    // cierre silencioso
                }
            }
        }
    }

    private void procesarUno(String idBarrido, FileSystemProvider fs, String carpetaPreservacion,
                             DocumentoPendiente doc, boolean esReproceso,
                             AtomicInteger exitosos, AtomicInteger fallidos, AtomicInteger omitidos) {
        long inicio = System.currentTimeMillis();
        try {
            Path origenLocal = fs.traerParaConversion(doc.rutaArchivo());
            // Re-deteccion por contenido (en remoto el analisis detecto solo por nombre)
            String mime = detector.detectarMime(origenLocal);

            // Regla de firma certificada: un PDF con firma digital embebida NO se
            // procesa — aunque en modo copia el original nunca se toca, generar una
            // copia de un documento que no se puede tocar sin invalidar su firma no
            // aporta nada. Se deja tal cual, solo se documenta hash/nombre/peso.
            if ("application/pdf".equals(mime) && firmaPdf.tieneFirmaDigital(origenLocal)) {
                registrarResultado(idBarrido, doc, esReproceso, "NO_REQUERIDA",
                        resultadoNoRequerida(origenLocal, mime), omitidos, omitidos, inicio,
                        "Documento PDF con firma digital embebida — no se procesa (firma certificada)",
                        "OMITIDO_FIRMA");
                return;
            }

            // ¿Ya esta en formato de preservacion? -> NO_REQUERIDA (doc §5.2)
            if (detector.yaEsFormatoPreservacion(origenLocal, mime)) {
                registrarResultado(idBarrido, doc, esReproceso, "NO_REQUERIDA",
                        resultadoNoRequerida(origenLocal, mime), omitidos, omitidos, inicio, null);
                return;
            }

            // FASE 2 — Contenedores (ZIP/GZIP/RAR) y almacenes de correo (PST/MBOX):
            // se procesan como PAQUETE (subcarpeta en preservacion/, un registro en BD)
            if (contenedores.esContenedor(mime)) {
                procesarPaquete(idBarrido, fs, carpetaPreservacion, doc, esReproceso, mime,
                        contenedores.extraer(origenLocal, mime,
                                Files.createTempDirectory("bot_paquete_")),
                        origenLocal, exitosos, fallidos, omitidos, inicio);
                return;
            }
            if (almacenesCorreo.esAlmacen(mime)) {
                procesarPaquete(idBarrido, fs, carpetaPreservacion, doc, esReproceso, mime,
                        almacenesCorreo.extraerMensajes(origenLocal, mime,
                                Files.createTempDirectory("bot_correos_")),
                        origenLocal, exitosos, fallidos, omitidos, inicio);
                return;
            }

            // Seleccion del conversor: el primero que soporte el MIME (doc §8.2)
            Conversor conversor = conversores.stream()
                    .filter(c -> c.soporta(mime))
                    .findFirst().orElse(null);
            if (conversor == null || !conversor.disponible()) {
                String causa = conversor == null
                        ? "Ningun conversor soporta el tipo " + mime
                        : "El conversor " + conversor.nombreYVersion() + " no esta disponible";
                // FALLIDO sin marcar intento: Mercurio CRONOS lo reintentara con sus conversores
                registrarResultado(idBarrido, doc, esReproceso, "FALLIDO",
                        ResultadoConversion.fallido(mime, causa), fallidos, omitidos, inicio, causa);
                return;
            }

            // Conversion a TEMPORAL local -> hash -> subida atomica (doc §5.1)
            String nombreDestino = nombreDestino(doc, conversor.extensionDestino(mime));
            Path temporalLocal = Files.createTempDirectory("bot_conv_").resolve(nombreDestino);
            ResultadoConversion conversion = conversor.convertir(origenLocal, temporalLocal);

            if (!conversion.exitoso()) {
                // FALLIDO sin marcar intento: queda disponible para el reintento de CRONOS
                registrarResultado(idBarrido, doc, esReproceso, "FALLIDO",
                        completar(conversion, origenLocal, null, mime, null),
                        fallidos, omitidos, inicio, conversion.mensajeError());
                return;
            }

            // Verificacion SHA-256 obligatoria antes del renombrado definitivo (doc §5.4)
            String hashOrigen = HashUtil.sha256(origenLocal);
            String hashDestino = HashUtil.sha256(temporalLocal);
            String rutaFinal = carpetaPreservacion.replace('\\', '/') + "/" + nombreDestino;
            fs.subirAtomico(temporalLocal, separadorNativo(rutaFinal, fs));

            ResultadoConversion completo = new ResultadoConversion(true, mime,
                    conversion.formatoDestino(), rutaFinal, hashOrigen, hashDestino,
                    Files.size(origenLocal),
                    Files.exists(temporalLocal) ? Files.size(temporalLocal) : tamanoRemoto(fs, rutaFinal),
                    conversion.herramientaVersion(), Instant.now(),
                    System.currentTimeMillis() - inicio, null);
            registrarResultado(idBarrido, doc, esReproceso, "EXITOSO", completo,
                    exitosos, omitidos, inicio, null);
        } catch (Exception e) {
            String causa = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            try {
                // FALLIDO sin marcar intento: queda disponible para el reintento de CRONOS
                registrarResultado(idBarrido, doc, esReproceso, "FALLIDO",
                        ResultadoConversion.fallido(doc.mimeDetectado(), causa),
                        fallidos, omitidos, inicio, causa);
            } catch (Exception errorBd) {
                // Ni siquiera el registro del fallo pudo escribirse en BD:
                // se cuenta y se deja en el log local, pero el barrido CONTINUA
                fallidos.incrementAndGet();
                log.error("No se pudo registrar en BD el fallo de {}: {}",
                        doc.rutaArchivo(), errorBd.getMessage());
            }
        }
    }

    /**
     * FASE 2 — Procesamiento de PAQUETES (contenedores y almacenes de correo, doc §6):
     * cada archivo interno se convierte segun su tipo y el resultado queda en
     * preservacion/&lt;base&gt;_v&lt;version&gt;_contenido/. El original nunca se toca.
     *
     * Modelo interino de BD (pendiente doc §16.6): UN registro por el paquete
     * completo; RUTA_DESTINO apunta a la subcarpeta. Si algun interno falla,
     * el paquete queda FALLIDO_DEFINITIVO con el detalle (los internos exitosos
     * si quedan escritos, para no perder trabajo).
     */
    private void procesarPaquete(String idBarrido, FileSystemProvider fs, String carpetaPreservacion,
                                 DocumentoPendiente doc, boolean esReproceso, String mimePaquete,
                                 List<Path> internos, Path origenLocal,
                                 AtomicInteger exitosos, AtomicInteger fallidos,
                                 AtomicInteger omitidos, long inicio) throws Exception {

        String nombreBase = nombreDestino(doc, "").replace(".", "");
        String carpetaPaquete = carpetaPreservacion.replace('\\', '/') + "/" + nombreBase + "_contenido";
        fs.asegurarCarpeta(separadorNativo(carpetaPaquete, fs));

        int internosOk = 0;
        long tamanoTotal = 0;
        StringBuilder hashesConcatenados = new StringBuilder();
        List<String> fallosInternos = new ArrayList<>();

        for (Path interno : internos) {
            try {
                String mimeInterno = detector.detectarMime(interno);
                Path convertido;
                if (detector.yaEsFormatoPreservacion(interno, mimeInterno)) {
                    convertido = interno; // ya conforme: se conserva tal cual (ej. .eml)
                } else {
                    Conversor conversor = conversores.stream()
                            .filter(c -> c.soporta(mimeInterno) && c.disponible())
                            .findFirst().orElse(null);
                    if (conversor == null) {
                        fallosInternos.add(interno.getFileName() + " (tipo sin conversor: " + mimeInterno + ")");
                        continue;
                    }
                    String nombreConvertido = sinExtension(interno.getFileName().toString())
                            + conversor.extensionDestino(mimeInterno);
                    convertido = interno.getParent().resolve("conv_" + nombreConvertido);
                    ResultadoConversion r = conversor.convertir(interno, convertido);
                    if (!r.exitoso()) {
                        fallosInternos.add(interno.getFileName() + " (" + r.mensajeError() + ")");
                        continue;
                    }
                }
                String nombreFinal = convertido.getFileName().toString().replaceFirst("^conv_", "");
                hashesConcatenados.append(HashUtil.sha256(convertido));
                tamanoTotal += Files.size(convertido);
                fs.subirAtomico(convertido, separadorNativo(carpetaPaquete + "/" + nombreFinal, fs));
                internosOk++;
            } catch (Exception e) {
                fallosInternos.add(interno.getFileName() + " (" + e.getMessage() + ")");
            }
        }

        boolean todoOk = fallosInternos.isEmpty() && internosOk > 0;
        String mensaje = todoOk ? null
                : (internos.isEmpty() ? "El paquete no contenia archivos procesables"
                : fallosInternos.size() + " de " + internos.size() + " internos fallaron: "
                  + String.join("; ", fallosInternos));

        ResultadoConversion resultado = new ResultadoConversion(todoOk, mimePaquete,
                "Paquete de preservacion (" + internosOk + " archivos)",
                carpetaPaquete, HashUtil.sha256(origenLocal),
                hashesConcatenados.isEmpty() ? null : HashUtil.sha256(hashesConcatenados.toString()),
                Files.size(origenLocal), tamanoTotal,
                "BOT-BARRIDO 1.0 + paquete fase 2", Instant.now(),
                System.currentTimeMillis() - inicio, mensaje);

        // Paquete con fallos internos -> FALLIDO sin intento (CRONOS podra reintentarlo)
        registrarResultado(idBarrido, doc, esReproceso,
                todoOk ? "EXITOSO" : "FALLIDO", resultado,
                todoOk ? exitosos : fallidos, omitidos, inicio, mensaje);
    }

    private static String sinExtension(String nombre) {
        int punto = nombre.lastIndexOf('.');
        return punto > 0 ? nombre.substring(0, punto) : nombre;
    }

    /** Ruta base (de las analizadas) a la que pertenece un archivo (util compartido). */
    private static String rutaBaseDe(String rutaArchivo, List<String> rutasBase) {
        return com.servisoft.botpreservacion.util.RutasUtil.rutaBaseDe(rutaArchivo, rutasBase);
    }

    private void registrarResultado(String idBarrido, DocumentoPendiente doc, boolean esReproceso,
                                    String estado, ResultadoConversion resultado,
                                    AtomicInteger contador, AtomicInteger omitidos,
                                    long inicio, String causa) {
        registrarResultado(idBarrido, doc, esReproceso, estado, resultado, contador, omitidos, inicio, causa, null);
    }

    /**
     * @param accionOverride si no es null, reemplaza la etiqueta que se muestra en el
     *        informe/consola (ej. "OMITIDO_FIRMA") sin afectar el ESTADO que se
     *        guarda en MERT_PRESERVACION_METADATOS (que debe seguir siendo
     *        EXITOSO/FALLIDO/NO_REQUERIDA para que la logica de salto de
     *        AnalisisService lo siga reconociendo como ya resuelto).
     */
    private void registrarResultado(String idBarrido, DocumentoPendiente doc, boolean esReproceso,
                                    String estado, ResultadoConversion resultado,
                                    AtomicInteger contador, AtomicInteger omitidos,
                                    long inicio, String causa, String accionOverride) {
        try {
            if (esReproceso) {
                preservacion.actualizarReproceso(doc, resultado, estado); // nunca insertar otro (doc §5.2)
            } else {
                preservacion.insertarResultado(doc, resultado, estado);
            }
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // NUNCA duplicar (doc §5.2): el documento ya fue registrado por otro proceso
            // (CRONOS, un barrido anterior o un analisis desactualizado).
            // Se OMITE y el barrido CONTINUA — un duplicado no aborta la ejecucion.
            omitidos.incrementAndGet();
            String causaOmision = "Ya registrado en MERT_PRESERVACION_METADATOS "
                    + "(analisis desactualizado o registrado por otro proceso); no se duplica";
            registros.registrar(new RegistroArchivo(idBarrido, doc.rutaArchivo(), "OMITIDO",
                    resultado.formatoOrigen(), null, resultado.hashSha256Origen(), null,
                    Instant.now(), System.currentTimeMillis() - inicio, causaOmision));
            auditoria.registrarEvento(AudiRepository.Evento.OMITIDO, "INSERT",
                    doc.idDocumento(), doc.tipDocumento(), null,
                    "{\"motivo\":\"ya-registrado\",\"ruta\":\""
                    + doc.rutaArchivo().replace("\\", "/") + "\"}");
            log.info("Documento {} ya registrado en BD; se omite sin duplicar", doc.idDocumento());
            return;
        }
        contador.incrementAndGet();

        String accion = accionOverride != null ? accionOverride : switch (estado) {
            case "EXITOSO" -> "CONVERTIDO";
            case "NO_REQUERIDA" -> "NO_REQUERIDA";
            default -> "FALLIDO";
        };
        registros.registrar(new RegistroArchivo(idBarrido, doc.rutaArchivo(), accion,
                resultado.formatoOrigen(), resultado.formatoDestino(),
                resultado.hashSha256Origen(), resultado.hashSha256Destino(),
                Instant.now(), System.currentTimeMillis() - inicio, causa));

        auditoria.registrarEvento(
                "EXITOSO".equals(estado) ? AudiRepository.Evento.CONVERSION
                        : "NO_REQUERIDA".equals(estado) ? AudiRepository.Evento.OMITIDO
                        : AudiRepository.Evento.FALLIDO,
                esReproceso ? "UPDATE" : "INSERT",
                doc.idDocumento(), doc.tipDocumento(),
                esReproceso ? "FALLIDO_DEFINITIVO" : null,
                "{\"estado\":\"" + estado + "\",\"ruta\":\"" + doc.rutaArchivo().replace("\\", "/") + "\"}");
    }

    /**
     * JSON del evento INICIO_BARRIDO, serializado con Jackson (no concatenacion
     * cruda): una ruta LOCAL de Windows trae backslashes ("C:\data\...") que,
     * sin escapar, invalidan el JSON en silencio — el Historial terminaba
     * mostrando ruta/modo en blanco para esas ejecuciones.
     */
    private String jsonInicio(ResumenAnalisis resumen) {
        try {
            return json.writeValueAsString(Map.of(
                    "ruta", resumen.rutaAnalizada(),
                    "modo", resumen.modoAcceso()));
        } catch (Exception e) {
            return "{}";
        }
    }

    private void terminar(String idBarrido, String estadoFinal, int totales, int procesados,
                          int exitosos, int fallidos, int omitidos) {
        registros.finalizarEjecucion(idBarrido);
        progresos.put(idBarrido, new ProgresoBarrido(idBarrido, estadoFinal,
                totales, procesados, exitosos, fallidos, omitidos, null));
        auditoria.registrarEvento(AudiRepository.Evento.FIN_BARRIDO, "EJECUCION", idBarrido,
                null, null, informes.resumenJson(idBarrido, estadoFinal,
                        totales, procesados, exitosos, fallidos, omitidos));
        try {
            informes.notificar(idBarrido); // doc §11.3 — no interrumpe si el SMTP falla
        } catch (Exception e) {
            String causaRaiz = e.getCause() == null ? e.getMessage()
                    : e.getCause().getClass().getSimpleName() + ": " + e.getCause().getMessage();
            log.warn("No se pudo notificar el informe del barrido {}: {} — causa: {}",
                    idBarrido, e.getMessage(), causaRaiz);
        }
    }

    public void detener(String idBarrido) {
        AtomicBoolean bandera = banderasDetencion.get(idBarrido);
        if (bandera == null) {
            throw new IllegalArgumentException("Barrido no encontrado: " + idBarrido);
        }
        bandera.set(true); // cooperativa: termina el archivo en curso y para (doc §10)
    }

    public ProgresoBarrido progreso(String idBarrido) {
        ProgresoBarrido p = progresos.get(idBarrido);
        if (p == null) {
            throw new IllegalArgumentException("Barrido no encontrado: " + idBarrido);
        }
        return p;
    }

    /**
     * Barrido EN_CURSO actual, o null si no hay ninguno. Permite que el frontend
     * recupere el estado tras recargar la pagina y muestre el indicador global.
     */
    public ProgresoBarrido barridoEnCurso() {
        return progresos.values().stream()
                .filter(p -> "EN_CURSO".equals(p.estado()))
                .findFirst()
                .orElse(null);
    }

    /** Con varios hilos puede haber varios archivos en curso a la vez; se listan juntos. */
    private void actualizarProgreso(String id, int totales, int procesados,
                                    int exitosos, int fallidos, int omitidos, Set<String> enCurso) {
        String actual = enCurso.isEmpty() ? null
                : enCurso.size() == 1 ? enCurso.iterator().next()
                : enCurso.size() + " en paralelo: " + String.join("  ·  ", enCurso);
        progresos.put(id, new ProgresoBarrido(id, "EN_CURSO", totales, procesados,
                exitosos, fallidos, omitidos, actual));
    }

    /**
     * Nombre destino: mismo nombre base del original + extension del formato de
     * preservacion (ej. 76507.docx -> preservacion/76507.pdf). Sin sufijos: el
     * nombre base es el IDDOCUMENTO (convencion Mercurio) y por documento solo se
     * procesa la mayor version, asi que no hay colisiones dentro de la ruta.
     */
    private static String nombreDestino(DocumentoPendiente doc, String extension) {
        String nombre = doc.rutaArchivo().replace('\\', '/');
        nombre = nombre.substring(nombre.lastIndexOf('/') + 1);
        int punto = nombre.lastIndexOf('.');
        String base = punto > 0 ? nombre.substring(0, punto) : nombre;
        return base + extension;
    }

    private static ResultadoConversion resultadoNoRequerida(Path origen, String mime) throws Exception {
        String hash = HashUtil.sha256(origen);
        return new ResultadoConversion(true, mime, mime, null, hash, hash,
                Files.size(origen), Files.size(origen),
                "BOT-BARRIDO 1.0", Instant.now(), 0, null);
    }

    private static ResultadoConversion completar(ResultadoConversion r, Path origen,
                                                 Path destino, String mime, String rutaFinal) throws Exception {
        return new ResultadoConversion(r.exitoso(), mime, r.formatoDestino(), rutaFinal,
                HashUtil.sha256(origen),
                destino != null && Files.exists(destino) ? HashUtil.sha256(destino) : null,
                Files.size(origen),
                destino != null && Files.exists(destino) ? Files.size(destino) : 0,
                r.herramientaVersion(), r.fechaConversionUtc(), r.duracionMs(), r.mensajeError());
    }

    private static String separadorNativo(String ruta, FileSystemProvider fs) {
        // En modo local Windows, Files.move necesita el separador nativo; en remoto siempre '/'
        return fs instanceof com.servisoft.botpreservacion.filesystem.LocalFileSystemProvider
                ? ruta.replace('/', java.io.File.separatorChar)
                : ruta;
    }

    private static long tamanoRemoto(FileSystemProvider fs, String ruta) {
        return 0; // el tamano destino remoto ya fue verificado en subirAtomico (doc §9)
    }
}
