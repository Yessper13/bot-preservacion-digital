package com.servisoft.botpreservacion.repository;

import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.config.ConexionBdService;
import com.servisoft.botpreservacion.config.DialectoSqlService;
import com.servisoft.botpreservacion.util.HashUtil;
import java.net.InetAddress;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;

/**
 * FASE 1 — Auditoria en la tabla existente MERT_AUDI de Mercurio (doc §11.4).
 * Estructura confirmada (18 columnas); el detalle extenso viaja en VALNUEVO (CLOB).
 *
 * CONFIRMADO: MERT_AUDI no tiene secuencia ni trigger — cada aplicacion asigna
 * IDAUDI por su cuenta. El Bot usa MAX(IDAUDI)+1 en el mismo INSERT (modo "max",
 * por defecto), con reintento ante colision de PK. El registro es BEST-EFFORT:
 * un fallo de auditoria no interrumpe el barrido, solo se loguea.
 */
@Repository
public class AudiRepository {

    public static final String MODULO = "BOT-PRESERVACION";
    public static final String VENTANA = "Barrido Preservacion Digital";
    public static final String VERSION_BOT = "1.0.0";

    /** Tipos de evento (columna OPCION, doc §11.4). */
    public enum Evento { INICIO_BARRIDO, FIN_BARRIDO, CONVERSION, OMITIDO, FALLIDO }

    private static final Logger log = LoggerFactory.getLogger(AudiRepository.class);

    private final ConexionBdService bd;
    private final BotConfigService config;
    private final DialectoSqlService dialecto;

    public AudiRepository(ConexionBdService bd, BotConfigService config, DialectoSqlService dialecto) {
        this.bd = bd;
        this.config = config;
        this.dialecto = dialecto;
    }

    public void registrarEvento(Evento evento, String operacion, String idRegistro,
                                String tipDocumento, String valorAntiguo, String detalleJson) {
        try {
            String usuario = config.get("bd.audi.usuario", MODULO);
            String hashRegistro = HashUtil.sha256(
                    evento + "|" + operacion + "|" + idRegistro + "|" + detalleJson);
            Object[] parametros = {
                    usuario,
                    evento == Evento.CONVERSION ? "ESTADO" : "*",
                    valorAntiguo, operacion, idRegistro, ipLocal(), tipDocumento,
                    MODULO, VENTANA, evento.name(), VERSION_BOT,
                    hashRegistro.substring(0, Math.min(100, hashRegistro.length())),
                    detalleJson};

            // bd.audi.modo (CONFIRMADO: MERT_AUDI no tiene secuencia ni trigger;
            // cada aplicacion asigna IDAUDI por su cuenta):
            //   max       -> IDAUDI = MAX(IDAUDI)+1 en el mismo INSERT (por defecto)
            //   secuencia -> <bd.audi.secuencia>.NEXTVAL (si algun cliente la tiene)
            //   trigger   -> Mercurio asigna IDAUDI con trigger; se omite la columna
            String modo = config.get("bd.audi.modo", "max");
            switch (modo.toLowerCase()) {
                case "trigger" -> bd.jdbc().update("""
                        INSERT INTO MERT_AUDI
                            (FECAUDI, IDUSUARIO, NOMTABLA, NOMCAMPO, VALANTIGUO, OPERACION,
                             IDREGISTRO, IP, TIPDOCUMENTO, MODULO, VENTANA, OPCION,
                             VERSION, HASH_REGISTRO, VALNUEVO)
                        VALUES (CURRENT_TIMESTAMP, ?, 'MERT_PRESERVACION_METADATOS', ?, ?, ?,
                                ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, parametros);
                case "secuencia" -> bd.jdbc().update("""
                        INSERT INTO MERT_AUDI
                            (FECAUDI, IDUSUARIO, NOMTABLA, NOMCAMPO, VALANTIGUO, OPERACION,
                             IDREGISTRO, IP, TIPDOCUMENTO, MODULO, VENTANA, OPCION,
                             VERSION, HASH_REGISTRO, VALNUEVO, IDAUDI)
                        VALUES (CURRENT_TIMESTAMP, ?, 'MERT_PRESERVACION_METADATOS', ?, ?, ?,
                                ?, ?, ?, ?, ?, ?, ?, ?, ?, %s)
                        """.formatted(dialecto.siguienteValor(
                                config.get("bd.audi.secuencia", "SEQ_MERT_AUDI"))), parametros);
                default -> insertarConMaxMasUno(parametros);
            }
        } catch (Exception e) {
            // Best-effort: la auditoria nunca interrumpe el barrido
            log.warn("No se pudo registrar el evento {} en MERT_AUDI: {}", evento, e.getMessage());
        }
    }

    /**
     * IDAUDI = MAX(IDAUDI)+1 dentro del mismo INSERT (subconsulta escalar).
     * Si Mercurio inserta en simultaneo y colisiona la PK, se reintenta hasta 3 veces.
     */
    private void insertarConMaxMasUno(Object[] parametros) {
        for (int intento = 1; ; intento++) {
            try {
                bd.jdbc().update("""
                        INSERT INTO MERT_AUDI
                            (FECAUDI, IDUSUARIO, NOMTABLA, NOMCAMPO, VALANTIGUO, OPERACION,
                             IDREGISTRO, IP, TIPDOCUMENTO, MODULO, VENTANA, OPCION,
                             VERSION, HASH_REGISTRO, VALNUEVO, IDAUDI)
                        VALUES (CURRENT_TIMESTAMP, ?, 'MERT_PRESERVACION_METADATOS', ?, ?, ?,
                                ?, ?, ?, ?, ?, ?, ?, ?, ?,
                                (SELECT COALESCE(MAX(IDAUDI), 0) + 1 FROM MERT_AUDI))
                        """, parametros);
                return;
            } catch (org.springframework.dao.DuplicateKeyException e) {
                if (intento >= 3) {
                    throw e;
                }
            }
        }
    }

    /** Fila cruda de MERT_AUDI para el historial de ejecuciones (doc: historial §historial). */
    public record EventoEjecucion(String idRegistro, String opcion, String detalleJson, Instant fecAudi) {
    }

    /**
     * Eventos INICIO_BARRIDO/FIN_BARRIDO del Bot (historial de ejecuciones),
     * mas recientes primero. Cada ejecucion aporta 1 o 2 filas (INICIO siempre;
     * FIN solo si la ejecucion llego a terminar — si la app se cae a mitad de
     * camino, esa ejecucion queda solo con su fila INICIO_BARRIDO).
     */
    public List<EventoEjecucion> listarEjecuciones() {
        String usuario = config.get("bd.audi.usuario", MODULO);
        return bd.jdbc().query("""
                SELECT IDREGISTRO, OPCION, VALNUEVO, FECAUDI
                  FROM MERT_AUDI
                 WHERE IDUSUARIO = ? AND OPERACION = 'EJECUCION'
                   AND OPCION IN ('INICIO_BARRIDO', 'FIN_BARRIDO')
                 ORDER BY FECAUDI DESC
                """,
                (rs, i) -> new EventoEjecucion(
                        rs.getString("IDREGISTRO"),
                        rs.getString("OPCION"),
                        rs.getString("VALNUEVO"),
                        rs.getTimestamp("FECAUDI") == null ? null : rs.getTimestamp("FECAUDI").toInstant()),
                usuario);
    }

    private static String ipLocal() {
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception e) {
            return "desconocida";
        }
    }
}
