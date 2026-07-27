package com.servisoft.botpreservacion.service;

import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.model.ResumenAnalisis;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * FASE 1 — Modo programado (doc §4.2): ciclo completo sin intervencion
 * (analisis -> barrido -> informe -> notificacion).
 *
 * El usuario define la programacion con CALENDARIO Y HORA (sin cron):
 *   programacion.tipo  = una-vez | diario | semanal
 *   programacion.fecha = 2026-07-20            (solo una-vez)
 *   programacion.hora  = 22:00
 *   programacion.dias  = 1,6,7                 (solo semanal; ISO: 1=lunes ... 7=domingo)
 *
 * Tick fijo cada minuto que relee la configuracion: los cambios desde el
 * frontend aplican sin reiniciar. "una-vez" se desactiva sola tras ejecutarse.
 */
@Service
public class ProgramacionService {

    private static final Logger log = LoggerFactory.getLogger(ProgramacionService.class);

    private final BotConfigService config;
    private final AnalisisService analisisService;
    private final BarridoService barridoService;

    private volatile LocalDateTime ultimaEvaluacion = LocalDateTime.now();
    private volatile boolean cicloEnCurso = false;

    public ProgramacionService(BotConfigService config,
                               AnalisisService analisisService,
                               BarridoService barridoService) {
        this.config = config;
        this.analisisService = analisisService;
        this.barridoService = barridoService;
    }

    @Scheduled(fixedDelay = 60_000)
    public void tick() {
        LocalDateTime ahora = LocalDateTime.now();
        if (!Boolean.parseBoolean(config.get("programacion.activa", "false")) || cicloEnCurso) {
            ultimaEvaluacion = ahora;
            return;
        }
        boolean disparar = debeDisparar(ahora);
        ultimaEvaluacion = ahora;
        if (disparar) {
            ejecutarCiclo();
        }
    }

    private boolean debeDisparar(LocalDateTime ahora) {
        try {
            LocalTime hora = LocalTime.parse(config.get("programacion.hora", "22:00"));
            String tipo = config.get("programacion.tipo", "diario");
            return switch (tipo) {
                case "una-vez" -> {
                    String fechaTexto = config.get("programacion.fecha", "");
                    if (fechaTexto.isBlank()) {
                        yield false;
                    }
                    LocalDateTime objetivo = LocalDate.parse(fechaTexto).atTime(hora);
                    boolean cruzado = ultimaEvaluacion.isBefore(objetivo) && !objetivo.isAfter(ahora);
                    if (cruzado) {
                        desactivarTrasEjecucionUnica(); // "una sola vez y ya"
                    }
                    yield cruzado;
                }
                case "semanal" -> {
                    String dias = config.get("programacion.dias", "");
                    boolean hoyIncluido = Arrays.asList(dias.split("[,;]\\s*"))
                            .contains(String.valueOf(ahora.getDayOfWeek().getValue()));
                    yield hoyIncluido && cruzoHoraDeHoy(ahora, hora);
                }
                default -> cruzoHoraDeHoy(ahora, hora); // diario
            };
        } catch (Exception e) {
            log.warn("Programacion invalida (tipo/fecha/hora): {}", e.getMessage());
            return false;
        }
    }

    /** true si la hora objetivo de HOY quedo entre la evaluacion anterior y ahora. */
    private boolean cruzoHoraDeHoy(LocalDateTime ahora, LocalTime hora) {
        LocalDateTime objetivo = ahora.toLocalDate().atTime(hora);
        return ultimaEvaluacion.isBefore(objetivo) && !objetivo.isAfter(ahora);
    }

    private void desactivarTrasEjecucionUnica() {
        config.set("programacion.activa", "false");
        config.guardar();
        log.info("Programacion 'una sola vez' ejecutada: queda desactivada automaticamente");
    }

    private void ejecutarCiclo() {
        cicloEnCurso = true;
        try {
            String modo = config.get("archivos.modo", "local");
            // MULTI-RUTA: todas las rutas configuradas van en UN solo analisis y
            // UN solo barrido (cada ruta conserva su propia carpeta preservacion/).
            // Esto ademas evita barridos concurrentes, que el sistema rechaza.
            java.util.List<String> rutas = java.util.Arrays
                    .stream(config.get("programacion.rutas", "").split("[,;]\\s*"))
                    .map(String::trim).filter(r -> !r.isEmpty()).toList();
            if (rutas.isEmpty()) {
                log.warn("Programacion activa pero sin rutas configuradas");
                return;
            }
            log.info("Ciclo programado: analizando {} ruta(s): {}", rutas.size(), rutas);
            String idAnalisis = analisisService.iniciarAnalisis(rutas, modo);
            esperarAnalisis(idAnalisis);
            ResumenAnalisis resumen = analisisService.obtener(idAnalisis);
            if (!"FINALIZADO".equals(resumen.estado())) {
                log.warn("Analisis programado termino en {}: {}",
                        resumen.estado(), resumen.mensajeError());
                return;
            }
            if (resumen.sinPreservacion() == 0) {
                log.info("Sin faltantes en las rutas programadas; no se lanza barrido");
                return;
            }
            // FALLIDO_DEFINITIVO nunca se reprocesa automaticamente: es opt-in humano (doc §5.2)
            // ignorarCheckpointPrevio=true SIEMPRE aqui: sin operador presente para decidir,
            // es preferible reprocesar de mas (la BD evita duplicados) a arrastrar en silencio
            // el progreso de un intento anterior no relacionado sobre la misma ruta.
            barridoService.iniciarBarrido(idAnalisis, false,
                    config.getInt("barrido.max-archivos-ejecucion", 0), true);
        } catch (Exception e) {
            log.error("Error en el ciclo programado", e);
        } finally {
            cicloEnCurso = false;
        }
    }

    private void esperarAnalisis(String idAnalisis) throws InterruptedException {
        for (int i = 0; i < 720; i++) { // hasta 1 hora
            String estado = analisisService.obtener(idAnalisis).estado();
            if (!"EN_CURSO".equals(estado)) {
                return;
            }
            Thread.sleep(5_000);
        }
    }
}
