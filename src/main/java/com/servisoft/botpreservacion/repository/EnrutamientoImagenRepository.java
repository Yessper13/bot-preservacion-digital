package com.servisoft.botpreservacion.repository;

import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.config.ConexionBdService;
import com.servisoft.botpreservacion.config.DialectoSqlService;
import com.servisoft.botpreservacion.model.DocumentoPendiente;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

/**
 * FASE 1 — Resolucion archivo <-> MERT_ENRUTAMIENTO_IMAGEN (doc §7).
 * PK compuesta: (IDDOCUMENTO, TIPDOCUMENTO, IDRUTAIMAGEN, VERSION_DOCUMENTO).
 *
 * ESQUEMA CONFIRMADO: MERT_ENRUTAMIENTO_IMAGEN.IDRUTAIMAGEN apunta a
 * MERT_RUTA_IMAGEN, cuya columna DESRUTAIMAGEN guarda la ruta (directorio)
 * donde Mercurio almacena los documentos.
 *
 * Matching por defecto (esquema Mercurio):
 *   1. Se consultan los documentos cuyas rutas (DESRUTAIMAGEN) coinciden con los
 *      directorios de los archivos escaneados.
 *   2. El archivo fisico se empareja por nombre base = IDDOCUMENTO
 *      (CONFIRMADO: ej. 2026500041.pdf, sin sufijos; si hay varias versiones, gana la mayor).
 *
 * Override: bd.matching.sql en bot-config.properties reemplaza todo el matching
 * para clientes con otra convencion (contrato: "IN (:rutas)" + columnas
 * IDDOCUMENTO, TIPDOCUMENTO, IDRUTAIMAGEN, VERSION_DOCUMENTO, RUTA_ARCHIVO).
 */
@Repository
public class EnrutamientoImagenRepository {

    private static final int TAMANO_LOTE = 500;

    private final ConexionBdService bd;
    private final BotConfigService config;
    private final DialectoSqlService dialecto;

    public EnrutamientoImagenRepository(ConexionBdService bd, BotConfigService config,
                                        DialectoSqlService dialecto) {
        this.bd = bd;
        this.config = config;
        this.dialecto = dialecto;
    }

    /**
     * @param rutaPorNormalizada mapa ruta-completa-normalizada ('/' y minusculas)
     *                           -> ruta original del repositorio
     * @param mimePorRuta        mapa ruta-original -> MIME detectado
     * @return ruta-original -> documento vinculado; las ausentes son "no vinculables" (doc §5.3)
     */
    public Map<String, DocumentoPendiente> resolverPorRutas(Map<String, String> rutaPorNormalizada,
                                                            Map<String, String> mimePorRuta) {
        String sqlPersonalizado = config.get("bd.matching.sql");
        return sqlPersonalizado == null || sqlPersonalizado.isBlank()
                ? resolverPorEsquemaMercurio(rutaPorNormalizada, mimePorRuta)
                : resolverConSqlPersonalizado(sqlPersonalizado, rutaPorNormalizada, mimePorRuta);
    }

    // ─── Matching por defecto: MERT_RUTA_IMAGEN.DESRUTAIMAGEN ───────────────

    private Map<String, DocumentoPendiente> resolverPorEsquemaMercurio(
            Map<String, String> rutaPorNormalizada, Map<String, String> mimePorRuta) {

        // 1. Directorios distintos de los archivos escaneados (sin barra final)
        List<String> directorios = rutaPorNormalizada.keySet().stream()
                .map(EnrutamientoImagenRepository::directorioDe)
                .distinct()
                .toList();

        // 2. Filas de enrutamiento cuyas rutas coinciden con esos directorios.
        //    Por documento+directorio se conserva la MAYOR version.
        record Fila(String idDocumento, String tipDocumento, String idRutaImagen, long version) { }
        Map<String, Fila> porDirYBase = new HashMap<>(); // clave: dir + '|' + base
        for (int desde = 0; desde < directorios.size(); desde += TAMANO_LOTE) {
            List<String> lote = directorios.subList(desde,
                    Math.min(desde + TAMANO_LOTE, directorios.size()));
            String marcadores = String.join(",", Collections.nCopies(lote.size(), "?"));
            // Backslash como literal SQL directo ('\\' en Java = un solo backslash en el
            // SQL resultante): valido en Oracle y SQL Server sin escapar nada (CHR(92)
            // solo evitaba el escape de Java en el text block, no una necesidad de Oracle).
            String rtrim = dialecto.rtrimBarra("REPLACE(r.DESRUTAIMAGEN, '\\', '/')");
            String sql = """
                    SELECT e.IDDOCUMENTO, e.TIPDOCUMENTO, e.IDRUTAIMAGEN, e.VERSION_DOCUMENTO,
                           LOWER(%1$s) AS RUTA_DIR
                    FROM   MERT_ENRUTAMIENTO_IMAGEN e
                    JOIN   MERT_RUTA_IMAGEN r ON r.IDRUTAIMAGEN = e.IDRUTAIMAGEN
                    WHERE  LOWER(%1$s) IN (%2$s)
                    """.formatted(rtrim, marcadores);
            bd.jdbc().query(sql, rs -> {
                String clave = rs.getString("RUTA_DIR") + "|" + rs.getString("IDDOCUMENTO").toLowerCase();
                Fila nueva = new Fila(rs.getString("IDDOCUMENTO"), rs.getString("TIPDOCUMENTO"),
                        rs.getString("IDRUTAIMAGEN"), rs.getLong("VERSION_DOCUMENTO"));
                Fila previa = porDirYBase.get(clave);
                if (previa == null || nueva.version() > previa.version()) {
                    porDirYBase.put(clave, nueva); // gana la mayor version
                }
            }, lote.toArray());
        }

        // 3. Emparejar cada archivo: nombre base (sin extension) = IDDOCUMENTO
        Map<String, DocumentoPendiente> vinculados = new HashMap<>();
        for (Map.Entry<String, String> entrada : rutaPorNormalizada.entrySet()) {
            String normalizada = entrada.getKey();
            String original = entrada.getValue();
            Fila fila = porDirYBase.get(directorioDe(normalizada) + "|" + baseDe(normalizada));
            if (fila != null) {
                vinculados.put(original, new DocumentoPendiente(
                        fila.idDocumento(), fila.tipDocumento(), fila.idRutaImagen(),
                        fila.version(), original, mimePorRuta.get(original)));
            }
        }
        return vinculados;
    }

    // ─── Override por SQL configurado (otras convenciones de cliente) ───────

    private Map<String, DocumentoPendiente> resolverConSqlPersonalizado(
            String plantillaSql, Map<String, String> rutaPorNormalizada,
            Map<String, String> mimePorRuta) {

        Map<String, DocumentoPendiente> vinculados = new HashMap<>();
        List<String> normalizadas = new ArrayList<>(rutaPorNormalizada.keySet());
        for (int desde = 0; desde < normalizadas.size(); desde += TAMANO_LOTE) {
            List<String> lote = normalizadas.subList(desde,
                    Math.min(desde + TAMANO_LOTE, normalizadas.size()));
            String marcadores = String.join(",", Collections.nCopies(lote.size(), "?"));
            String sql = plantillaSql.replace(":rutas", marcadores);
            bd.jdbc().query(sql, rs -> {
                String original = rutaPorNormalizada.get(rs.getString("RUTA_ARCHIVO"));
                if (original != null) {
                    vinculados.put(original, new DocumentoPendiente(
                            rs.getString("IDDOCUMENTO"), rs.getString("TIPDOCUMENTO"),
                            rs.getString("IDRUTAIMAGEN"), rs.getLong("VERSION_DOCUMENTO"),
                            original, mimePorRuta.get(original)));
                }
            }, lote.toArray());
        }
        return vinculados;
    }

    /**
     * Actualiza el archivo vinculado tras el reemplazo en sitio (doc §5.1 revisado):
     * el original fue sustituido por el documento con preservacion digital, asi que
     * el nombre+extension y el hash que Mercurio tiene registrados deben reflejarlo.
     * No se tocan ESTADO/SNPROCESADO/IDUSUARIO/FECINDEXADO/HASHFIRMA: son campos de
     * flujo de trabajo/firma propios de Mercurio/CRONOS, ajenos a este reemplazo.
     */
    public void actualizarPreservacion(DocumentoPendiente doc, String nombreArchivo,
                                       String hashSha256, long pesoBytes) {
        bd.jdbc().update("""
                UPDATE MERT_ENRUTAMIENTO_IMAGEN
                SET NOMARCHIVO = ?, HASH = ?, PESOIMAGEN = ?
                WHERE IDDOCUMENTO = ? AND TIPDOCUMENTO = ? AND IDRUTAIMAGEN = ? AND VERSION_DOCUMENTO = ?
                """,
                nombreArchivo, hashSha256, pesoBytes,
                doc.idDocumento(), doc.tipDocumento(), doc.idRutaImagen(), doc.versionDocumento());
    }

    /**
     * Exclusion de plantillas del sistema sin firmar (doc §5.3).
     * SQL opcional (bd.matching.plantillas-sql) mientras se define el criterio
     * con el cliente (pendiente doc §16.4). Sin configurar: no excluye.
     */
    public boolean esPlantillaSinFirmar(DocumentoPendiente documento) {
        String sql = config.get("bd.matching.plantillas-sql");
        if (sql == null || sql.isBlank()) {
            return false; // pendiente §16.4
        }
        Integer coincidencias = bd.jdbc().queryForObject(sql, Integer.class,
                documento.idDocumento(), documento.tipDocumento());
        return coincidencias != null && coincidencias > 0;
    }

    // ─── Auxiliares de ruta normalizada ('/' y minusculas) ──────────────────

    /** Directorio (sin barra final) de una ruta normalizada. */
    static String directorioDe(String rutaNormalizada) {
        int barra = rutaNormalizada.lastIndexOf('/');
        return barra <= 0 ? "" : rutaNormalizada.substring(0, barra);
    }

    /** Nombre base sin extension de una ruta normalizada. */
    static String baseDe(String rutaNormalizada) {
        String nombre = rutaNormalizada.substring(rutaNormalizada.lastIndexOf('/') + 1);
        int punto = nombre.lastIndexOf('.');
        return punto > 0 ? nombre.substring(0, punto) : nombre;
    }
}
