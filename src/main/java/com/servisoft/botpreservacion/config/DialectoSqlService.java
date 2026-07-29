package com.servisoft.botpreservacion.config;

import org.springframework.stereotype.Service;

/**
 * Fragmentos de SQL que SI varian entre Oracle y SQL Server (motor elegido en
 * el wizard de conexion, propiedad bd.motor). El resto de las diferencias
 * (SYSDATE, NVL, IN de tupla) se resuelven en los repositorios con SQL ANSI
 * portable (CURRENT_TIMESTAMP, COALESCE, OR-de-ANDs) y no necesitan pasar por
 * aqui — ver EnrutamientoImagenRepository/AudiRepository/PreservacionMetadatosRepository.
 */
@Service
public class DialectoSqlService {

    public static final String ORACLE = "oracle";
    public static final String SQLSERVER = "sqlserver";

    private final BotConfigService config;

    public DialectoSqlService(BotConfigService config) {
        this.config = config;
    }

    public boolean esOracle() {
        return ORACLE.equals(config.get("bd.motor", ORACLE));
    }

    public String driverClass() {
        return driverClassDe(config.get("bd.motor", ORACLE));
    }

    public String testQuery() {
        return testQueryDe(config.get("bd.motor", ORACLE));
    }

    /** RTRIM de un solo caracter ('/'): Oracle admite el 2do argumento, T-SQL no. */
    public String rtrimBarra(String expresionSql) {
        if (esOracle()) {
            return "RTRIM(" + expresionSql + ", '/')";
        }
        return "CASE WHEN RIGHT(" + expresionSql + ", 1) = '/' "
                + "THEN LEFT(" + expresionSql + ", LEN(" + expresionSql + ") - 1) "
                + "ELSE " + expresionSql + " END";
    }

    /** Siguiente valor de una secuencia, usable inline dentro de un VALUES(...). */
    public String siguienteValor(String secuencia) {
        return esOracle() ? secuencia + ".NEXTVAL" : "NEXT VALUE FOR " + secuencia;
    }

    /** Oracle exige "FROM DUAL" en un SELECT sin tabla; T-SQL no lo admite ni lo necesita. */
    public String fromDualOpcional() {
        return esOracle() ? " FROM DUAL" : "";
    }

    /** Driver/test-query para un motor AUN NO GUARDADO (wizard probando antes de guardar). */
    public static String driverClassDe(String motor) {
        return SQLSERVER.equals(motor)
                ? "com.microsoft.sqlserver.jdbc.SQLServerDriver"
                : "oracle.jdbc.OracleDriver";
    }

    public static String testQueryDe(String motor) {
        return SQLSERVER.equals(motor) ? "SELECT 1" : "SELECT 1 FROM DUAL";
    }
}
