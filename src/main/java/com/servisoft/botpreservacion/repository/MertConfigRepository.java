package com.servisoft.botpreservacion.repository;

import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.config.ConexionBdService;
import com.servisoft.botpreservacion.config.DialectoSqlService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;

/**
 * FASE 1 — Persistencia de la ruta del repositorio en la tabla existente
 * MERT_CONFIG de Mercurio (requerimiento: la ruta elegida con el examinador
 * en el analisis inicial queda registrada en la configuracion de Mercurio,
 * siguiendo el patron de filas como CARTATEMP).
 *
 * Estructura de MERT_CONFIG:
 *   IDCONFIGURACION VARCHAR2(100) NOT NULL · DESCONFIGURACION VARCHAR2(200)
 *   NOMVARIABLE VARCHAR2(70) NOT NULL      · NOMTIPO VARCHAR2(100)
 *   DESVALOR VARCHAR2(750) NOT NULL        · NOMVENTANA VARCHAR2(50) NOT NULL
 *
 * MERGE idempotente (mismo patron del toggle PRESERVACION_DIGITAL de CRONOS).
 */
@Repository
public class MertConfigRepository {

    /** Variable por defecto donde queda la ruta del barrido (configurable). */
    public static final String VARIABLE_RUTA = "BOT_BARRIDO_RUTA";

    private static final Logger log = LoggerFactory.getLogger(MertConfigRepository.class);

    private final ConexionBdService bd;
    private final BotConfigService config;
    private final DialectoSqlService dialecto;

    public MertConfigRepository(ConexionBdService bd, BotConfigService config, DialectoSqlService dialecto) {
        this.bd = bd;
        this.config = config;
        this.dialecto = dialecto;
    }

    /**
     * Registra (o actualiza) en MERT_CONFIG la ruta del repositorio seleccionada
     * con el examinador. Best-effort: un fallo aqui no impide el analisis.
     */
    public void guardarRutaSeleccionada(String ruta) {
        try {
            String variable = nombreVariable();
            // "FROM DUAL" solo aplica a Oracle; T-SQL no lo admite ni lo necesita.
            // T-SQL ademas exige punto y coma al final de un MERGE (Oracle lo acepta
            // igual con o sin el via JDBC, asi que se agrega solo para SQL Server).
            bd.jdbc().update("""
                    MERGE INTO MERT_CONFIG tgt
                    USING (SELECT ? AS NOMVARIABLE%s) src
                    ON (tgt.NOMVARIABLE = src.NOMVARIABLE)
                    WHEN MATCHED THEN UPDATE SET tgt.DESVALOR = ?
                    WHEN NOT MATCHED THEN INSERT
                      (IDCONFIGURACION, DESCONFIGURACION, NOMVARIABLE, NOMTIPO, DESVALOR, NOMVENTANA)
                    VALUES ('PRESERVACION',
                            'Ruta del repositorio seleccionada para el barrido de preservacion digital',
                            ?, NULL, ?, 'Bot Preservacion Digital')%s
                    """.formatted(dialecto.fromDualOpcional(), dialecto.esOracle() ? "" : ";"),
                    variable, recortar(ruta, 750), variable, recortar(ruta, 750));
        } catch (Exception e) {
            log.warn("No se pudo registrar la ruta seleccionada en MERT_CONFIG: {}", e.getMessage());
        }
    }

    /** Ultima ruta registrada en MERT_CONFIG, o null si no existe la fila. */
    public String leerRutaSeleccionada() {
        try {
            var lista = bd.jdbc().queryForList(
                    "SELECT DESVALOR FROM MERT_CONFIG WHERE NOMVARIABLE = ?",
                    String.class, nombreVariable());
            return lista.isEmpty() ? null : lista.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    private String nombreVariable() {
        return config.get("bd.config.nomvariable", VARIABLE_RUTA);
    }

    private static String recortar(String v, int maximo) {
        return v != null && v.length() > maximo ? v.substring(0, maximo) : v;
    }
}
