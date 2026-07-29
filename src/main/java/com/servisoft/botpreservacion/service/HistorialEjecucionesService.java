package com.servisoft.botpreservacion.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.servisoft.botpreservacion.model.HistorialEjecucion;
import com.servisoft.botpreservacion.model.ProgresoBarrido;
import com.servisoft.botpreservacion.repository.AudiRepository;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

/**
 * Historial de ejecuciones del barrido (programadas o manuales), reconstruido
 * desde MERT_AUDI: unica fuente persistente entre reinicios de la aplicacion
 * (el detalle archivo-a-archivo de RegistroEjecucionService vive solo en
 * memoria). Cada ejecucion deja 1 evento INICIO_BARRIDO y, si llega a
 * terminar, 1 evento FIN_BARRIDO con el resumen completo. Si la aplicacion
 * se cae a mitad de un barrido (sin FIN_BARRIDO), se completa con el
 * checkpoint en disco para no perder la evidencia de lo ya procesado.
 */
@Service
public class HistorialEjecucionesService {

    private final AudiRepository auditoria;
    private final CheckpointService checkpoints;
    private final BarridoService barrido;
    private final ObjectMapper json = new ObjectMapper();

    public HistorialEjecucionesService(AudiRepository auditoria, CheckpointService checkpoints,
                                       BarridoService barrido) {
        this.auditoria = auditoria;
        this.checkpoints = checkpoints;
        this.barrido = barrido;
    }

    private static final class Acumulado {
        String ruta;
        String modo;
        Instant inicioAudi;
        JsonNode fin;
        Instant finAudi;
    }

    public List<HistorialEjecucion> listar() {
        Map<String, Acumulado> porEjecucion = new LinkedHashMap<>();
        for (AudiRepository.EventoEjecucion ev : auditoria.listarEjecuciones()) {
            Acumulado acumulado = porEjecucion.computeIfAbsent(ev.idRegistro(), k -> new Acumulado());
            JsonNode nodo = leerJson(ev.detalleJson());
            if ("INICIO_BARRIDO".equals(ev.opcion())) {
                acumulado.ruta = textoDe(nodo, "ruta");
                acumulado.modo = textoDe(nodo, "modo");
                acumulado.inicioAudi = ev.fecAudi();
            } else if ("FIN_BARRIDO".equals(ev.opcion())) {
                acumulado.fin = nodo;
                acumulado.finAudi = ev.fecAudi();
            }
        }

        String idEnCurso = idBarridoEnCurso();
        List<HistorialEjecucion> resultado = new ArrayList<>();
        for (Map.Entry<String, Acumulado> entrada : porEjecucion.entrySet()) {
            resultado.add(construir(entrada.getKey(), entrada.getValue(), idEnCurso));
        }
        return resultado;
    }

    /**
     * Una ejecucion puntual del historial persistente (doc: informe de una
     * ejecucion pasada tras reiniciar el bot, cuando ya no esta en memoria).
     */
    public HistorialEjecucion obtener(String idEjecucion) {
        return listar().stream()
                .filter(h -> idEjecucion.equals(h.idEjecucion()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "Ejecucion no encontrada en el historial: " + idEjecucion));
    }

    private HistorialEjecucion construir(String idEjecucion, Acumulado a, String idEnCurso) {
        if (a.fin != null) {
            return new HistorialEjecucion(idEjecucion, textoDe(a.fin, "estado"),
                    a.ruta, a.modo,
                    instanteDe(a.fin, "inicioUtc", a.inicioAudi),
                    instanteDe(a.fin, "finUtc", a.finAudi),
                    enteroDe(a.fin, "totalRecorridos"),
                    enteroDe(a.fin, "procesados"),
                    enteroDe(a.fin, "convertidos"),
                    enteroDe(a.fin, "fallidos"),
                    enteroDe(a.fin, "omitidos"));
        }
        if (idEjecucion.equals(idEnCurso)) {
            ProgresoBarrido p = barrido.barridoEnCurso();
            return new HistorialEjecucion(idEjecucion, "EN_CURSO", a.ruta, a.modo,
                    a.inicioAudi, null, p.totales(), p.procesados(), p.exitosos(), p.fallidos(), p.omitidos());
        }
        // Sin FIN_BARRIDO y no es la ejecucion activa: se interrumpio (caida/cierre
        // inesperado). El checkpoint en disco es la unica evidencia de lo procesado.
        CheckpointService.Checkpoint cp = checkpoints.buscarPorId(idEjecucion);
        if (cp == null) {
            return new HistorialEjecucion(idEjecucion, "SIN_FINALIZAR", a.ruta, a.modo,
                    a.inicioAudi, null, null, 0, 0, 0, 0);
        }
        int procesados = cp.completados() != null ? cp.completados().size() : cp.posicion();
        // finalizado=true sin FIN_BARRIDO en MERT_AUDI = se DESCARTO explicitamente
        // (checkpoints.descartar) en vez de completarse; distinto de una caida real.
        String estado = cp.finalizado() ? "DESCARTADO" : "INTERRUMPIDO";
        return new HistorialEjecucion(idEjecucion, estado, a.ruta, a.modo,
                a.inicioAudi, null, null, procesados, cp.exitosos(), cp.fallidos(), cp.omitidos());
    }

    private String idBarridoEnCurso() {
        ProgresoBarrido p = barrido.barridoEnCurso();
        return p == null ? null : p.idBarrido();
    }

    private JsonNode leerJson(String texto) {
        if (texto == null || texto.isBlank()) {
            return null;
        }
        try {
            return json.readTree(texto);
        } catch (Exception e) {
            return null;
        }
    }

    private String textoDe(JsonNode nodo, String campo) {
        if (nodo == null || !nodo.hasNonNull(campo)) {
            return null;
        }
        return nodo.get(campo).asText();
    }

    private int enteroDe(JsonNode nodo, String campo) {
        return nodo != null && nodo.hasNonNull(campo) ? nodo.get(campo).asInt() : 0;
    }

    private Instant instanteDe(JsonNode nodo, String campo, Instant respaldo) {
        String texto = textoDe(nodo, campo);
        if (texto == null || texto.isBlank() || "null".equals(texto)) {
            return respaldo;
        }
        try {
            return Instant.parse(texto);
        } catch (Exception e) {
            return respaldo;
        }
    }

    // ─── Excel — misma identidad visual del panel (doc: hero azul marino) ───

    private static final String NAVY  = "0D2B52";
    private static final String NAVY2 = "12386E";
    private static final String AZUL  = "1E5EFF";
    private static final String VERDE = "10B981";
    private static final String ROJO  = "EF4444";
    private static final String NARANJA = "F97316";
    private static final String GRIS  = "7C8AA5";
    private static final String FONDO_FILA_PAR = "F7F9FC";
    private static final String BORDE = "E6EBF4";

    private static final String[] ENCABEZADOS = {
            "Ejecución", "Inicio", "Fin", "Duración", "Ruta analizada", "Modo",
            "Estado", "Total", "Procesados", "Convertidos", "Fallidos", "Omitidos"};
    private static final int[] ANCHOS_COLUMNA = { 38, 20, 20, 12, 60, 8, 14, 9, 11, 12, 10, 10 };

    private static final DateTimeFormatter FORMATO_FECHA =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss").withZone(ZoneId.systemDefault());

    /** Descarga en Excel del historial completo — misma identidad visual del panel. */
    public byte[] generarExcel() {
        List<HistorialEjecucion> lista = listar();
        try (XSSFWorkbook libro = new XSSFWorkbook();
             ByteArrayOutputStream salida = new ByteArrayOutputStream()) {
            XSSFSheet hoja = libro.createSheet("Historial de ejecuciones");
            int ultimaColumna = ENCABEZADOS.length - 1;

            int fila = pintarTitulo(libro, hoja, lista.size(), ultimaColumna);
            fila++;
            int filaEncabezadoTabla = fila;
            fila = pintarEncabezadoTabla(libro, hoja, fila);
            pintarDetalle(libro, hoja, lista, fila);

            for (int i = 0; i <= ultimaColumna; i++) {
                hoja.setColumnWidth(i, ANCHOS_COLUMNA[i] * 256);
            }
            hoja.createFreezePane(0, filaEncabezadoTabla + 1);

            libro.write(salida);
            return salida.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo generar el historial en Excel", e);
        }
    }

    private int pintarTitulo(XSSFWorkbook libro, XSSFSheet hoja, int totalEjecuciones, int ultimaColumna) {
        XSSFCellStyle estiloTitulo = estiloBase(libro);
        aplicarRelleno(estiloTitulo, NAVY);
        aplicarFuente(libro, estiloTitulo, "FFFFFF", (short) 16, true, false);
        estiloTitulo.setAlignment(HorizontalAlignment.LEFT);

        XSSFCellStyle estiloSubtitulo = estiloBase(libro);
        aplicarRelleno(estiloSubtitulo, NAVY);
        aplicarFuente(libro, estiloSubtitulo, "C9D6EE", (short) 10, false, true);
        estiloSubtitulo.setAlignment(HorizontalAlignment.LEFT);

        XSSFRow filaTitulo = hoja.createRow(0);
        filaTitulo.setHeightInPoints(30);
        celda(filaTitulo, 0, "Bot de Preservación Digital — Historial de Ejecuciones", estiloTitulo);
        for (int i = 1; i <= ultimaColumna; i++) {
            celda(filaTitulo, i, "", estiloTitulo);
        }
        hoja.addMergedRegion(new CellRangeAddress(0, 0, 0, ultimaColumna));

        XSSFRow filaSub = hoja.createRow(1);
        filaSub.setHeightInPoints(18);
        celda(filaSub, 0, totalEjecuciones + " ejecución(es) registrada(s) · Servisoft · Mercurio", estiloSubtitulo);
        for (int i = 1; i <= ultimaColumna; i++) {
            celda(filaSub, i, "", estiloSubtitulo);
        }
        hoja.addMergedRegion(new CellRangeAddress(1, 1, 0, ultimaColumna));
        return 2;
    }

    private int pintarEncabezadoTabla(XSSFWorkbook libro, XSSFSheet hoja, int filaInicial) {
        XSSFCellStyle estilo = estiloBase(libro);
        aplicarRelleno(estilo, NAVY2);
        aplicarFuente(libro, estilo, "FFFFFF", (short) 10, true, false);
        estilo.setAlignment(HorizontalAlignment.CENTER);
        estilo.setVerticalAlignment(VerticalAlignment.CENTER);

        XSSFRow filaEncabezado = hoja.createRow(filaInicial);
        filaEncabezado.setHeightInPoints(20);
        for (int i = 0; i < ENCABEZADOS.length; i++) {
            celda(filaEncabezado, i, ENCABEZADOS[i], estilo);
        }
        return filaInicial + 1;
    }

    private void pintarDetalle(XSSFWorkbook libro, XSSFSheet hoja, List<HistorialEjecucion> lista, int filaInicial) {
        int fila = filaInicial;
        for (HistorialEjecucion h : lista) {
            boolean par = (fila - filaInicial) % 2 == 1;
            XSSFCellStyle base = estiloDetalle(libro, par, null);
            XSSFCellStyle estiloEstado = estiloChipEstado(libro, h.estado());

            XSSFRow f = hoja.createRow(fila++);
            celda(f, 0, h.idEjecucion(), base);
            celda(f, 1, h.inicio() == null ? "" : FORMATO_FECHA.format(h.inicio()), base);
            celda(f, 2, h.fin() == null ? "" : FORMATO_FECHA.format(h.fin()), base);
            celda(f, 3, duracionTexto(h.inicio(), h.fin()), base);
            celda(f, 4, vacio(h.rutaAnalizada()), base);
            celda(f, 5, vacio(h.modoAcceso()).toUpperCase(), base);
            celda(f, 6, h.estado(), estiloEstado);
            celda(f, 7, h.totalRecorridos() == null ? "—" : String.valueOf(h.totalRecorridos()), base);
            celda(f, 8, String.valueOf(h.procesados()), base);
            celda(f, 9, String.valueOf(h.exitosos()), base);
            celda(f, 10, String.valueOf(h.fallidos()), base);
            celda(f, 11, String.valueOf(h.omitidos()), base);
        }
        if (lista.isEmpty()) {
            XSSFRow f = hoja.createRow(fila);
            XSSFCellStyle vacio = estiloDetalle(libro, false, null);
            aplicarFuente(libro, vacio, GRIS, (short) 10, false, true);
            celda(f, 0, "Aún no se ha registrado ninguna ejecución.", vacio);
            hoja.addMergedRegion(new CellRangeAddress(fila, fila, 0, ENCABEZADOS.length - 1));
        }
    }

    private XSSFCellStyle estiloChipEstado(XSSFWorkbook libro, String estado) {
        String fondo;
        String texto;
        switch (estado) {
            case "FINALIZADO" -> { fondo = "E5F8F1"; texto = VERDE; }
            case "ERROR" -> { fondo = "FEECEC"; texto = ROJO; }
            case "EN_CURSO" -> { fondo = "EEF4FF"; texto = AZUL; }
            case "DETENIDO", "INTERRUMPIDO", "DESCARTADO" -> { fondo = "FFF1E7"; texto = NARANJA; }
            default -> { fondo = "F1F3F8"; texto = GRIS; }
        }
        XSSFCellStyle estilo = estiloDetalle(libro, false, fondo);
        aplicarFuente(libro, estilo, texto, (short) 10, true, false);
        estilo.setAlignment(HorizontalAlignment.CENTER);
        return estilo;
    }

    private static String duracionTexto(Instant inicio, Instant fin) {
        if (inicio == null || fin == null) {
            return "—";
        }
        Duration d = Duration.between(inicio, fin);
        if (d.isNegative()) {
            return "—";
        }
        long horas = d.toHours();
        long minutos = d.toMinutesPart();
        long segundos = d.toSecondsPart();
        if (horas > 0) {
            return "%dh %02dm".formatted(horas, minutos);
        }
        if (minutos > 0) {
            return "%dm %02ds".formatted(minutos, segundos);
        }
        return segundos + "s";
    }

    private XSSFCellStyle estiloBase(XSSFWorkbook libro) {
        XSSFCellStyle estilo = libro.createCellStyle();
        estilo.setVerticalAlignment(VerticalAlignment.CENTER);
        return estilo;
    }

    private XSSFCellStyle estiloDetalle(XSSFWorkbook libro, boolean filaPar, String colorFondo) {
        XSSFCellStyle estilo = estiloBase(libro);
        aplicarFuente(libro, estilo, "16223A", (short) 10, false, false);
        aplicarRelleno(estilo, colorFondo != null ? colorFondo : (filaPar ? FONDO_FILA_PAR : "FFFFFF"));
        estilo.setBorderBottom(BorderStyle.THIN);
        estilo.setBottomBorderColor(new XSSFColor(hexARgb(BORDE), null));
        return estilo;
    }

    private void aplicarRelleno(XSSFCellStyle estilo, String colorHex) {
        estilo.setFillForegroundColor(new XSSFColor(hexARgb(colorHex), null));
        estilo.setFillPattern(FillPatternType.SOLID_FOREGROUND);
    }

    private void aplicarFuente(XSSFWorkbook libro, XSSFCellStyle estilo, String colorHex,
                               short tamano, boolean negrilla, boolean cursiva) {
        XSSFFont fuente = libro.createFont();
        fuente.setFontHeightInPoints(tamano);
        fuente.setBold(negrilla);
        fuente.setItalic(cursiva);
        fuente.setColor(new XSSFColor(hexARgb(colorHex), null));
        fuente.setFontName("Calibri");
        estilo.setFont(fuente);
    }

    private static byte[] hexARgb(String hex) {
        return new byte[] {
                (byte) Integer.parseInt(hex.substring(0, 2), 16),
                (byte) Integer.parseInt(hex.substring(2, 4), 16),
                (byte) Integer.parseInt(hex.substring(4, 6), 16)
        };
    }

    private static void celda(XSSFRow fila, int columna, String valor, XSSFCellStyle estilo) {
        var celda = fila.createCell(columna);
        celda.setCellValue(valor == null ? "" : valor);
        celda.setCellStyle(estilo);
    }

    private static String vacio(String v) {
        return v == null ? "" : v;
    }
}
