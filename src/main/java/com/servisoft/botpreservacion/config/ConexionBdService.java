package com.servisoft.botpreservacion.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Conexion DINAMICA contra la BD de Mercurio — Oracle o SQL Server segun
 * bd.motor (doc §3, §12). No hay DataSource de Spring al arranque: se
 * construye cuando el wizard valida la configuracion, y se reconstruye si
 * esta cambia.
 *
 * POOL DE CONEXIONES (HikariCP, ya incluido por spring-boot-starter-jdbc):
 * antes se usaba DriverManagerDataSource, que abre una conexion TCP+auth
 * NUEVA en cada llamada a jdbc() — contra una BD remota (WAN) esto anadia
 * uno o dos handshakes completos POR DOCUMENTO (INSERT en
 * MERT_PRESERVACION_METADATOS + INSERT en MERT_AUDI), y era el principal
 * cuello de botella del barrido. El pool reutiliza conexiones ya abiertas.
 */
@Service
public class ConexionBdService {

    private final BotConfigService config;
    private final DialectoSqlService dialecto;
    private volatile HikariDataSource dataSource;

    public ConexionBdService(BotConfigService config, DialectoSqlService dialecto) {
        this.config = config;
        this.dialecto = dialecto;
    }

    /**
     * Prueba una conexion SIN guardarla ni crear pool (endpoint POST /api/config/bd/probar).
     * El motor aun no esta guardado en bot-config.properties en este punto (el wizard
     * puede estar probando antes de decidir guardar), por eso se resuelve el driver
     * directo del parametro en vez de via DialectoSqlService (que lee el motor YA guardado).
     */
    public void probar(String url, String usuario, String clave, String motor) throws Exception {
        Class.forName(DialectoSqlService.driverClassDe(motor));
        try (Connection con = DriverManager.getConnection(url, usuario, clave)) {
            con.isValid(5);
        }
    }

    /** JdbcTemplate sobre el pool vigente. Lanza si la BD no esta configurada. */
    public JdbcTemplate jdbc() {
        if (dataSource == null) {
            sincronizarDesdeConfig();
        }
        return new JdbcTemplate(dataSource);
    }

    /** (Re)construye el pool desde bot-config.properties, cerrando el anterior si existia. */
    public synchronized void sincronizarDesdeConfig() {
        if (!config.bdConfigurada()) {
            throw new IllegalStateException(
                    "La base de datos no esta configurada. Complete el wizard de conexion.");
        }
        HikariDataSource anterior = dataSource;
        dataSource = crearPool(config.get("bd.url"),
                config.get("bd.usuario"),
                config.getDescifrado("bd.clave"));
        if (anterior != null) {
            anterior.close();
        }
    }

    public boolean disponible() {
        try {
            jdbc().execute(dialecto.testQuery());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private HikariDataSource crearPool(String url, String usuario, String clave) {
        HikariConfig hc = new HikariConfig();
        hc.setPoolName("bot-preservacion-bd");
        hc.setDriverClassName(dialecto.driverClass());
        hc.setJdbcUrl(url);
        hc.setUsername(usuario);
        hc.setPassword(clave);
        // Tamano modesto: barrido secuencial + consultas del frontend + eventos de auditoria
        hc.setMinimumIdle(2);
        hc.setMaximumPoolSize(8);
        hc.setConnectionTimeout(15_000);   // esperar por una conexion del pool
        hc.setValidationTimeout(5_000);
        hc.setIdleTimeout(5 * 60_000);
        hc.setMaxLifetime(25 * 60_000);    // por debajo de timeouts tipicos de firewall/Oracle
        hc.setConnectionTestQuery(dialecto.testQuery());
        return new HikariDataSource(hc);
    }
}
