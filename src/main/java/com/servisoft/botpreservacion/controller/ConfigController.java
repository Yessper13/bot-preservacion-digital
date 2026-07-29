package com.servisoft.botpreservacion.controller;

import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.config.ConexionBdService;
import com.servisoft.botpreservacion.config.DialectoSqlService;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Wizard de configuracion (doc §4.1 paso 3, §10):
 *   POST /api/config/bd/probar   — prueba SIN guardar
 *   POST /api/config/bd          — guarda tras prueba exitosa (clave cifrada)
 *   POST /api/config/ftp/probar  · POST /api/config/ftp
 *   POST /api/config/sftp/probar · POST /api/config/sftp  (usuario/clave o llave privada)
 */
@RestController
@RequestMapping("/api/config")
public class ConfigController {

    private final BotConfigService config;
    private final ConexionBdService bd;

    public ConfigController(BotConfigService config, ConexionBdService bd) {
        this.config = config;
        this.bd = bd;
    }

    // ── Base de datos: Oracle o SQL Server ──────────────────

    @PostMapping("/bd/probar")
    public Map<String, Object> probarBd(@RequestBody Map<String, String> datos) {
        try {
            bd.probar(datos.get("url"), datos.get("usuario"), datos.get("clave"),
                    datos.getOrDefault("motor", DialectoSqlService.ORACLE));
            return Map.of("ok", true);
        } catch (Exception e) {
            return Map.of("ok", false, "error", e.getMessage());
        }
    }

    @PostMapping("/bd")
    public Map<String, Object> guardarBd(@RequestBody Map<String, String> datos) throws Exception {
        String motor = datos.getOrDefault("motor", DialectoSqlService.ORACLE);
        bd.probar(datos.get("url"), datos.get("usuario"), datos.get("clave"), motor); // solo se guarda si valida
        config.set("bd.motor", motor);
        config.set("bd.url", datos.get("url"));
        config.set("bd.usuario", datos.get("usuario"));
        config.setCifrado("bd.clave", datos.get("clave"));
        config.guardar();
        bd.sincronizarDesdeConfig();
        return Map.of("ok", true);
    }

    // ── FTP ────────────────────────────────────────────────

    @PostMapping("/ftp/probar")
    public Map<String, Object> probarFtp(@RequestBody Map<String, String> datos) {
        try (var ftp = new com.servisoft.botpreservacion.filesystem.FtpFileSystemProvider(
                datos.get("host"),
                Integer.parseInt(datos.getOrDefault("puerto", "21")),
                datos.get("usuario"), datos.get("clave"),
                datos.getOrDefault("cifrado", "ninguno"))) {
            ftp.conectar();
            return Map.of("ok", true);
        } catch (Exception e) {
            return Map.of("ok", false, "error", e.getMessage());
        }
    }

    @PostMapping("/ftp")
    public Map<String, Object> guardarFtp(@RequestBody Map<String, String> datos) {
        config.set("archivos.modo", "ftp");
        config.set("ftp.host", datos.get("host"));
        config.set("ftp.puerto", datos.getOrDefault("puerto", "21"));
        config.set("ftp.usuario", datos.get("usuario"));
        config.setCifrado("ftp.clave", datos.get("clave"));
        config.set("ftp.cifrado", datos.getOrDefault("cifrado", "ninguno")); // estilo WinSCP
        config.guardar();
        return Map.of("ok", true);
    }

    // ── SFTP (doc §9: sshj, clave o llave SSH) ─────────────

    @PostMapping("/sftp/probar")
    public Map<String, Object> probarSftp(@RequestBody Map<String, String> datos) {
        String llave = datos.get("llavePrivada");
        try (var sftp = new com.servisoft.botpreservacion.filesystem.SftpFileSystemProvider(
                datos.get("host"),
                Integer.parseInt(datos.getOrDefault("puerto", "22")),
                datos.get("usuario"), datos.get("clave"),
                llave == null || llave.isBlank() ? null : java.nio.file.Path.of(llave),
                datos.get("llavePassphrase"),
                null)) { // prueba sin known_hosts; la conexion definitiva lo usa
            sftp.conectar();
            return Map.of("ok", true);
        } catch (Exception e) {
            return Map.of("ok", false, "error", e.getMessage());
        }
    }

    @PostMapping("/sftp")
    public Map<String, Object> guardarSftp(@RequestBody Map<String, String> datos) {
        config.set("archivos.modo", "sftp");
        config.set("sftp.host", datos.get("host"));
        config.set("sftp.puerto", datos.getOrDefault("puerto", "22"));
        config.set("sftp.usuario", datos.get("usuario"));
        if (datos.get("clave") != null && !datos.get("clave").isBlank()) {
            config.setCifrado("sftp.clave", datos.get("clave"));
        }
        if (datos.get("llavePrivada") != null && !datos.get("llavePrivada").isBlank()) {
            config.set("sftp.llave-privada", datos.get("llavePrivada"));
            if (datos.get("llavePassphrase") != null) {
                config.setCifrado("sftp.llave-passphrase", datos.get("llavePassphrase"));
            }
        }
        config.guardar();
        return Map.of("ok", true);
    }
}
