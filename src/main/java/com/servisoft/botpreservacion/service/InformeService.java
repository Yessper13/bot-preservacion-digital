package com.servisoft.botpreservacion.service;

import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.model.ConfigCorreoNotificacion;
import com.servisoft.botpreservacion.model.InformeBarrido;
import com.servisoft.botpreservacion.model.RegistroArchivo;
import com.servisoft.botpreservacion.repository.ConfigCorreoNotificacionRepository;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Properties;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

/**
 * FASE 1 — Informe de ejecucion y notificacion (doc §11.3).
 * Al finalizar el barrido, el frontend consulta obtenerInforme() y lo muestra
 * en pantalla; la UNICA descarga ofrecida al cliente es en Excel (.xlsx), con
 * los MISMOS colores e identidad visual del panel web del Bot.
 *
 * La CUENTA SMTP para notificar SIEMPRE se toma de la tabla existente de
 * Mercurio MERT_CONFIG_CORREO_NOTIFICACION (fila con ESTADO='A'); el Bot no
 * mantiene credenciales SMTP propias. Los DESTINATARIOS del informe si son
 * configuracion propia del Bot (pantalla Programacion).
 */
@Service
public class InformeService {

    private static final Logger log = LoggerFactory.getLogger(InformeService.class);

    // Misma paleta que css/estilos.css (:root)
    private static final String NAVY   = "0D2B52";
    private static final String NAVY2  = "12386E";
    private static final String AZUL   = "1E5EFF";
    private static final String VERDE  = "10B981";
    private static final String ROJO   = "EF4444";
    private static final String NARANJA= "F97316";
    private static final String MORADO = "8B5CF6";
    private static final String GRIS   = "7C8AA5";
    private static final String FONDO_FILA_PAR = "F7F9FC";
    private static final String BORDE  = "E6EBF4";

    private static final String[] ENCABEZADOS = {
            "Archivo", "Acción", "Formato origen", "Formato destino",
            "SHA-256 origen", "SHA-256 destino", "Fecha (hora local)", "Duración (ms)", "Causa"};
    private static final int[] ANCHOS_COLUMNA = { 34, 15, 20, 22, 30, 30, 20, 14, 40 };

    private static final DateTimeFormatter FORMATO_FECHA =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss").withZone(ZoneId.systemDefault());

    private final BotConfigService config;
    private final RegistroEjecucionService registros;
    private final ConfigCorreoNotificacionRepository correoConfig;

    public InformeService(BotConfigService config, RegistroEjecucionService registros,
                          ConfigCorreoNotificacionRepository correoConfig) {
        this.config = config;
        this.registros = registros;
        this.correoConfig = correoConfig;
    }

    /**
     * Informe consolidado para mostrar en pantalla. inicio/fin se reciben como
     * parametro (no se leen internamente de RegistroEjecucionService) para que
     * el llamador pueda servir ejecuciones que ya no estan en memoria (bot
     * reiniciado): en ese caso vienen del historial persistente en MERT_AUDI
     * (ver BarridoController.informe / HistorialEjecucionesService). El detalle
     * fila-a-fila (registrosDe) SI sabe reconstruirse solo desde el log en disco.
     */
    public InformeBarrido obtenerInforme(String idBarrido, String estado, Instant inicio, Instant fin,
                                         int totales, int procesados, int exitosos, int fallidos,
                                         int omitidos) {
        return new InformeBarrido(idBarrido, estado, inicio, fin,
                totales, procesados, exitosos, fallidos, omitidos,
                registros.registrosDe(idBarrido));
    }

    /**
     * Unica descarga ofrecida al cliente: Excel con la misma identidad visual
     * del Bot — cabecera azul marino, tarjetas de resumen y chips de color por
     * acción (verde=convertido, rojo=fallido, morado=no requerida),
     * igual que en el panel web.
     */
    public byte[] generarExcel(String idBarrido) {
        List<RegistroArchivo> lista = registros.registrosDe(idBarrido);
        long exitosos = lista.stream().filter(r -> esExito(r.accion())).count();
        long fallidos = lista.stream().filter(r -> "FALLIDO".equals(r.accion())).count();
        // "OMITIDOS" en el resumen = documentos NO_REQUERIDA (ya estaban en formato de
        // preservacion, no hizo falta convertir; el hash y MERT_ENRUTAMIENTO_IMAGEN
        // igual se actualizaron). No es un "no se hizo nada" — no existe tal caso: un
        // registro que choca con otro proceso en paralelo se reporta con su resultado
        // real (CONVERTIDO/FALLIDO/NO_REQUERIDA), nunca como OMITIDO.
        long omitidos = lista.stream().filter(r -> "NO_REQUERIDA".equals(r.accion())).count();

        try (XSSFWorkbook libro = new XSSFWorkbook();
             ByteArrayOutputStream salida = new ByteArrayOutputStream()) {
            XSSFSheet hoja = libro.createSheet("Informe de barrido");
            int ultimaColumna = ENCABEZADOS.length - 1;

            int fila = 0;
            fila = pintarTitulo(libro, hoja, idBarrido, ultimaColumna, fila);
            fila = pintarResumen(libro, hoja, lista.size(), exitosos, fallidos, omitidos, ultimaColumna, fila);
            fila++; // fila en blanco antes de la tabla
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
            throw new IllegalStateException("No se pudo generar el informe Excel", e);
        }
    }

    // ─── Bloque 1: título estilo banner (doc: hero azul marino del panel) ───

    private int pintarTitulo(XSSFWorkbook libro, XSSFSheet hoja, String idBarrido,
                             int ultimaColumna, int filaInicial) {
        XSSFCellStyle estiloTitulo = estiloBase(libro);
        aplicarRelleno(estiloTitulo, NAVY);
        aplicarFuente(libro, estiloTitulo, "FFFFFF", (short) 16, true, false);
        estiloTitulo.setAlignment(HorizontalAlignment.LEFT);
        estiloTitulo.setVerticalAlignment(VerticalAlignment.CENTER);

        XSSFCellStyle estiloSubtitulo = estiloBase(libro);
        aplicarRelleno(estiloSubtitulo, NAVY);
        aplicarFuente(libro, estiloSubtitulo, "C9D6EE", (short) 10, false, true);
        estiloSubtitulo.setAlignment(HorizontalAlignment.LEFT);

        XSSFRow filaTitulo = hoja.createRow(filaInicial);
        filaTitulo.setHeightInPoints(30);
        celda(filaTitulo, 0, "Bot de Preservación Digital — Informe de Barrido", estiloTitulo);
        for (int i = 1; i <= ultimaColumna; i++) {
            celda(filaTitulo, i, "", estiloTitulo);
        }
        hoja.addMergedRegion(new CellRangeAddress(filaInicial, filaInicial, 0, ultimaColumna));

        XSSFRow filaSub = hoja.createRow(filaInicial + 1);
        filaSub.setHeightInPoints(18);
        celda(filaSub, 0, "Ejecución " + idBarrido + " · Servisoft · Mercurio", estiloSubtitulo);
        for (int i = 1; i <= ultimaColumna; i++) {
            celda(filaSub, i, "", estiloSubtitulo);
        }
        hoja.addMergedRegion(new CellRangeAddress(filaInicial + 1, filaInicial + 1, 0, ultimaColumna));

        return filaInicial + 2;
    }

    // ─── Bloque 2: tarjetas de resumen (doc: tarjetas del panel con chip de color) ───

    private int pintarResumen(XSSFWorkbook libro, XSSFSheet hoja, int total, long exitosos,
                              long fallidos, long omitidos, int ultimaColumna, int filaInicial) {
        record Tarjeta(String etiqueta, long valor, String color) {}
        List<Tarjeta> tarjetas = List.of(
                new Tarjeta("TOTAL", total, GRIS),
                new Tarjeta("EXITOSOS", exitosos, VERDE),
                new Tarjeta("FALLIDOS", fallidos, ROJO),
                new Tarjeta("NO REQUERIDOS", omitidos, AZUL));

        XSSFRow filaEtiqueta = hoja.createRow(filaInicial);
        XSSFRow filaValor = hoja.createRow(filaInicial + 1);
        filaValor.setHeightInPoints(24);

        int columnasPorTarjeta = Math.max(1, (ultimaColumna + 1) / tarjetas.size());
        int col = 0;
        for (Tarjeta t : tarjetas) {
            int desde = col;
            int hasta = Math.min(ultimaColumna, col + columnasPorTarjeta - 1);

            XSSFCellStyle estiloEtiqueta = estiloBase(libro);
            aplicarFuente(libro, estiloEtiqueta, GRIS, (short) 9, true, false);
            estiloEtiqueta.setAlignment(HorizontalAlignment.LEFT);
            celda(filaEtiqueta, desde, t.etiqueta(), estiloEtiqueta);
            for (int i = desde + 1; i <= hasta; i++) {
                celda(filaEtiqueta, i, "", estiloEtiqueta);
            }
            if (hasta > desde) {
                hoja.addMergedRegion(new CellRangeAddress(filaInicial, filaInicial, desde, hasta));
            }

            XSSFCellStyle estiloValor = estiloBase(libro);
            aplicarFuente(libro, estiloValor, t.color(), (short) 18, true, false);
            estiloValor.setAlignment(HorizontalAlignment.LEFT);
            celda(filaValor, desde, String.valueOf(t.valor()), estiloValor);
            for (int i = desde + 1; i <= hasta; i++) {
                celda(filaValor, i, "", estiloValor);
            }
            if (hasta > desde) {
                hoja.addMergedRegion(new CellRangeAddress(filaInicial + 1, filaInicial + 1, desde, hasta));
            }
            col = hasta + 1;
        }
        return filaInicial + 2;
    }

    // ─── Bloque 3: cabecera de la tabla (doc: .tabla th del panel — navy) ───

    private int pintarEncabezadoTabla(XSSFWorkbook libro, XSSFSheet hoja, int filaInicial) {
        XSSFCellStyle estilo = estiloBase(libro);
        aplicarRelleno(estilo, NAVY2);
        aplicarFuente(libro, estilo, "FFFFFF", (short) 10, true, false);
        estilo.setAlignment(HorizontalAlignment.CENTER);
        estilo.setVerticalAlignment(VerticalAlignment.CENTER);
        estilo.setBorderBottom(BorderStyle.THIN);
        estilo.setBottomBorderColor(colorDe(libro, NAVY2));

        XSSFRow filaEncabezado = hoja.createRow(filaInicial);
        filaEncabezado.setHeightInPoints(20);
        for (int i = 0; i < ENCABEZADOS.length; i++) {
            celda(filaEncabezado, i, ENCABEZADOS[i], estilo);
        }
        return filaInicial + 1;
    }

    // ─── Bloque 4: detalle, con chip de color por acción (doc: .chip-accion del panel) ───

    private void pintarDetalle(XSSFWorkbook libro, XSSFSheet hoja, List<RegistroArchivo> lista, int filaInicial) {
        XSSFCellStyle estiloNormal = estiloDetalle(libro, false, null);
        XSSFCellStyle estiloAlterno = estiloDetalle(libro, true, null);

        int fila = filaInicial;
        for (RegistroArchivo r : lista) {
            boolean par = (fila - filaInicial) % 2 == 1;
            XSSFCellStyle base = par ? estiloAlterno : estiloNormal;
            XSSFCellStyle estiloAccion = estiloChipAccion(libro, r.accion());

            XSSFRow f = hoja.createRow(fila++);
            celda(f, 0, nombreArchivo(r.rutaArchivo()), base);
            celda(f, 1, vacio(r.accion()), estiloAccion);
            celda(f, 2, vacio(r.formatoOrigen()), base);
            celda(f, 3, vacio(r.formatoDestino()), base);
            celda(f, 4, vacio(r.hashSha256Origen()), base);
            celda(f, 5, vacio(r.hashSha256Destino()), base);
            celda(f, 6, r.fechaUtc() == null ? "" : FORMATO_FECHA.format(r.fechaUtc()), base);
            celda(f, 7, String.valueOf(r.duracionMs()), base);
            celda(f, 8, vacio(r.causa()), base);
        }
        if (lista.isEmpty()) {
            XSSFRow f = hoja.createRow(fila);
            XSSFCellStyle vacio = estiloDetalle(libro, false, null);
            aplicarFuente(libro, vacio, GRIS, (short) 10, false, true);
            celda(f, 0, "Sin documentos procesados en este barrido.", vacio);
            hoja.addMergedRegion(new CellRangeAddress(fila, fila, 0, ENCABEZADOS.length - 1));
        }
    }

    /** Chip de color por acción — MISMOS colores que .ca-* en css/estilos.css. */
    private XSSFCellStyle estiloChipAccion(XSSFWorkbook libro, String accion) {
        String fondo;
        String texto;
        if (esExito(accion)) {           // .ca-CONVERTIDO / .ca-EXITOSO
            fondo = "E5F8F1"; texto = VERDE;
        } else if ("FALLIDO".equals(accion)) {
            fondo = "FEECEC"; texto = ROJO;
        } else if ("NO_REQUERIDA".equals(accion)) {
            fondo = "F3E8FF"; texto = MORADO;
        } else {                          // OMITIDO
            fondo = "EEF4FF"; texto = AZUL;
        }
        XSSFCellStyle estilo = estiloDetalle(libro, false, fondo);
        aplicarFuente(libro, estilo, texto, (short) 10, true, false);
        estilo.setAlignment(HorizontalAlignment.CENTER);
        return estilo;
    }

    // ─── Utilidades de estilo ────────────────────────────────────────────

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
        estilo.setBottomBorderColor(colorDe(libro, BORDE));
        estilo.setWrapText(false);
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

    private XSSFColor colorDe(XSSFWorkbook libro, String colorHex) {
        return new XSSFColor(hexARgb(colorHex), null);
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

    private static boolean esExito(String accion) {
        return "CONVERTIDO".equals(accion) || "EXITOSO".equals(accion);
    }

    private static String nombreArchivo(String rutaArchivo) {
        if (rutaArchivo == null) {
            return "";
        }
        String normalizada = rutaArchivo.replace('\\', '/');
        int barra = normalizada.lastIndexOf('/');
        return barra >= 0 ? normalizada.substring(barra + 1) : normalizada;
    }

    // ─── Auditoría y notificación (sin cambios de comportamiento) ────────

    /** Resumen JSON para VALNUEVO de MERT_AUDI en el evento FIN_BARRIDO (doc §11.4). */
    public String resumenJson(String idBarrido, String estadoFinal, int totales,
                              int procesados, int exitosos, int fallidos, int omitidos) {
        return """
                {"idEjecucion":"%s","estado":"%s","inicioUtc":"%s","finUtc":"%s",\
                "totalRecorridos":%d,"procesados":%d,"convertidos":%d,"fallidos":%d,"omitidos":%d}"""
                .formatted(idBarrido, estadoFinal, registros.inicioDe(idBarrido), registros.finDe(idBarrido),
                        totales, procesados, exitosos, fallidos, omitidos);
    }

    /**
     * Notificacion del informe al canal configurado (doc §11.3), adjunto en Excel.
     * La cuenta SMTP SIEMPRE se toma de MERT_CONFIG_CORREO_NOTIFICACION
     * (fila con ESTADO='A'); los destinatarios son configuracion propia del Bot.
     */
    public void notificar(String idBarrido) {
        String destinatarios = config.get("notificacion.destinatarios");
        if (destinatarios == null || destinatarios.isBlank()) {
            return; // sin destinatarios configurados: se omite silenciosamente
        }
        ConfigCorreoNotificacion cuenta = correoConfig.obtenerActiva();
        if (cuenta == null) {
            log.warn("No se pudo notificar el barrido {}: sin configuracion SMTP activa "
                    + "en MERT_CONFIG_CORREO_NOTIFICACION (ESTADO='A')", idBarrido);
            return;
        }
        try {
            JavaMailSenderImpl remitente = new JavaMailSenderImpl();
            remitente.setHost(cuenta.host());
            remitente.setPort(cuenta.puerto());
            remitente.setUsername(cuenta.correo());
            remitente.setPassword(cuenta.clave());
            Properties props = remitente.getJavaMailProperties();
            props.put("mail.smtp.auth", "true");
            props.put("mail.smtp.starttls.enable", "true");
            props.put("mail.smtp.connectiontimeout", "10000");
            props.put("mail.smtp.timeout", "10000");

            List<RegistroArchivo> lista = registros.registrosDe(idBarrido);
            long fallidos = lista.stream().filter(r -> "FALLIDO".equals(r.accion())).count();

            MimeMessage mensaje = remitente.createMimeMessage();
            MimeMessageHelper ayudante = new MimeMessageHelper(mensaje, true, "UTF-8");
            ayudante.setTo(destinatarios.split("[,;]\\s*"));
            ayudante.setFrom(cuenta.correo());
            ayudante.setSubject("Bot Preservacion — informe de barrido " + idBarrido
                    + (fallidos > 0 ? " (" + fallidos + " fallidos)" : " (sin fallos)"));
            ayudante.setText("Informe de la ejecucion " + idBarrido + ".\n"
                    + "Inicio (UTC): " + registros.inicioDe(idBarrido) + "\n"
                    + "Fin (UTC):    " + registros.finDe(idBarrido) + "\n"
                    + "Registros:    " + lista.size() + " · Fallidos: " + fallidos + "\n\n"
                    + "El detalle completo va adjunto en Excel.");
            ayudante.addAttachment("informe-barrido-" + idBarrido + ".xlsx",
                    new org.springframework.core.io.ByteArrayResource(generarExcel(idBarrido)));
            remitente.send(mensaje);
        } catch (Exception e) {
            throw new IllegalStateException("Fallo la notificacion SMTP del informe", e);
        }
    }

    private static String vacio(String v) {
        return v == null ? "" : v;
    }
}
