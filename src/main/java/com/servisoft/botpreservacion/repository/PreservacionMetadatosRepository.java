package com.servisoft.botpreservacion.repository;

import com.servisoft.botpreservacion.config.ConexionBdService;
import com.servisoft.botpreservacion.model.DocumentoPendiente;
import com.servisoft.botpreservacion.model.ResultadoConversion;
import java.sql.Timestamp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

/**
 * FASE 1 — Acceso a MERT_PRESERVACION_METADATOS (doc §5.2, §5.4).
 * El Bot INSERTA el resultado final (EXITOSO/FALLIDO_DEFINITIVO/NO_REQUERIDA) —
 * nunca PENDIENTE, que es propiedad de CRONOS. La restriccion UQ_MERT_PRESERV_DOC
 * es la garantia ultima contra duplicados (doc §2).
 */
@Repository
public class PreservacionMetadatosRepository {

    /**
     * Lotes para no exceder el limite de listas IN de Oracle (doc §7) ni el
     * limite de ~2100 parametros por consulta de SQL Server (500 filas x 4
     * columnas = 2000 parametros, dentro del limite).
     */
    private static final int TAMANO_LOTE = 500;

    private final ConexionBdService bd;

    public PreservacionMetadatosRepository(ConexionBdService bd) {
        this.bd = bd;
    }

    /**
     * Estado actual de preservacion por documento, para la logica de salto (doc §5.2).
     * Los documentos sin registro no aparecen en el mapa devuelto.
     */
    public Map<DocumentoPendiente, String> consultarEstados(List<DocumentoPendiente> documentos) {
        Map<DocumentoPendiente, String> estados = new HashMap<>();
        // Indice por clave compuesta para reasociar las filas devueltas
        Map<String, DocumentoPendiente> porClave = new HashMap<>();
        for (DocumentoPendiente d : documentos) {
            porClave.put(claveDe(d.idDocumento(), d.tipDocumento(), d.idRutaImagen(),
                    d.versionDocumento()), d);
        }
        for (int desde = 0; desde < documentos.size(); desde += TAMANO_LOTE) {
            List<DocumentoPendiente> lote =
                    documentos.subList(desde, Math.min(desde + TAMANO_LOTE, documentos.size()));
            // OR-de-ANDs en vez de "IN ((?,?,?,?),...)": ese IN de tupla de fila
            // (row-value) lo soporta Oracle pero NO T-SQL. Esta forma es portable
            // en ambos motores sin bifurcar (doc: soporte SQL Server).
            String condiciones = String.join(" OR ", java.util.Collections.nCopies(lote.size(),
                    "(IDDOCUMENTO = ? AND TIPDOCUMENTO = ? AND IDRUTAIMAGEN = ? AND VERSION_DOCUMENTO = ?)"));
            String sql = """
                    SELECT IDDOCUMENTO, TIPDOCUMENTO, IDRUTAIMAGEN, VERSION_DOCUMENTO, ESTADO
                    FROM MERT_PRESERVACION_METADATOS
                    WHERE %s
                    """.formatted(condiciones);
            Object[] parametros = new Object[lote.size() * 4];
            int i = 0;
            for (DocumentoPendiente d : lote) {
                parametros[i++] = d.idDocumento();
                parametros[i++] = d.tipDocumento();
                parametros[i++] = d.idRutaImagen();
                parametros[i++] = d.versionDocumento();
            }
            bd.jdbc().query(sql, rs -> {
                DocumentoPendiente doc = porClave.get(claveDe(
                        rs.getString("IDDOCUMENTO"), rs.getString("TIPDOCUMENTO"),
                        rs.getString("IDRUTAIMAGEN"), rs.getLong("VERSION_DOCUMENTO")));
                if (doc != null) {
                    estados.put(doc, rs.getString("ESTADO"));
                }
            }, parametros);
        }
        return estados;
    }

    /**
     * Inserta el resultado final con los mismos metadatos que CRONOS (doc §5.4).
     * FALLIDO se inserta con INTENTOS=0 (sin marcar el intento): asi el reintento
     * automatico de Mercurio CRONOS parte de cero sobre ese documento.
     */
    public void insertarResultado(DocumentoPendiente doc, ResultadoConversion r, String estado) {
        int intentos = "FALLIDO".equals(estado) ? 0 : 1;
        bd.jdbc().update("""
                INSERT INTO MERT_PRESERVACION_METADATOS
                    (IDDOCUMENTO, TIPDOCUMENTO, IDRUTAIMAGEN, VERSION_DOCUMENTO,
                     ESTADO, FECHA_HORA_CONVERSION, FORMATO_ORIGEN, FORMATO_DESTINO,
                     RUTA_DESTINO, HASH_SHA256_ORIGEN, HASH_SHA256_DESTINO,
                     TAMANO_BYTES_ORIGEN, TAMANO_BYTES_DESTINO, HERRAMIENTA_VERSION,
                     INTENTOS, MENSAJE_ERROR)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,
                doc.idDocumento(), doc.tipDocumento(), doc.idRutaImagen(), doc.versionDocumento(),
                estado,
                r.fechaConversionUtc() == null ? null : Timestamp.from(r.fechaConversionUtc()),
                r.formatoOrigen(), r.formatoDestino(), r.rutaDestino(),
                r.hashSha256Origen(), r.hashSha256Destino(),
                r.tamanoBytesOrigen(), r.tamanoBytesDestino(),
                r.herramientaVersion(), intentos, recortar(r.mensajeError(), 2000));
    }

    /**
     * Reproceso de FALLIDO_DEFINITIVO: ACTUALIZA el registro existente, nunca inserta otro (doc §5.2).
     * El intento solo se marca si el resultado fue exitoso; un reproceso fallido queda
     * como FALLIDO con INTENTOS reiniciado a 0, para que CRONOS lo reintente.
     */
    public void actualizarReproceso(DocumentoPendiente doc, ResultadoConversion r, String estado) {
        String expresionIntentos = "FALLIDO".equals(estado) ? "0" : "INTENTOS + 1";
        bd.jdbc().update("""
                UPDATE MERT_PRESERVACION_METADATOS
                SET ESTADO = ?, FECHA_HORA_CONVERSION = ?, FORMATO_ORIGEN = ?, FORMATO_DESTINO = ?,
                    RUTA_DESTINO = ?, HASH_SHA256_ORIGEN = ?, HASH_SHA256_DESTINO = ?,
                    TAMANO_BYTES_ORIGEN = ?, TAMANO_BYTES_DESTINO = ?, HERRAMIENTA_VERSION = ?,
                    INTENTOS = %s, MENSAJE_ERROR = ?
                WHERE IDDOCUMENTO = ? AND TIPDOCUMENTO = ? AND IDRUTAIMAGEN = ? AND VERSION_DOCUMENTO = ?
                """.formatted(expresionIntentos),
                estado,
                r.fechaConversionUtc() == null ? null : Timestamp.from(r.fechaConversionUtc()),
                r.formatoOrigen(), r.formatoDestino(), r.rutaDestino(),
                r.hashSha256Origen(), r.hashSha256Destino(),
                r.tamanoBytesOrigen(), r.tamanoBytesDestino(), r.herramientaVersion(),
                recortar(r.mensajeError(), 2000),
                doc.idDocumento(), doc.tipDocumento(), doc.idRutaImagen(), doc.versionDocumento());
    }

    private static String claveDe(String id, String tip, String ruta, long version) {
        return id + "|" + tip + "|" + ruta + "|" + version;
    }

    private static String recortar(String texto, int maximo) {
        return texto == null || texto.length() <= maximo ? texto : texto.substring(0, maximo);
    }
}
