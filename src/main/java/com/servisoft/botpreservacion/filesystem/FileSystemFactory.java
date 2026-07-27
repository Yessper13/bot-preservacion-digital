package com.servisoft.botpreservacion.filesystem;

import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.config.RutasAplicacion;
import java.nio.file.Path;
import org.springframework.stereotype.Component;

/**
 * Construye el FileSystemProvider segun el modo configurado:
 * archivos.modo = local | ftp | sftp (doc §9, §12).
 */
@Component
public class FileSystemFactory {

    private final BotConfigService config;
    private final RutasAplicacion rutas;

    public FileSystemFactory(BotConfigService config, RutasAplicacion rutas) {
        this.config = config;
        this.rutas = rutas;
    }

    public FileSystemProvider crear() {
        return crear(config.get("archivos.modo", "local"));
    }

    public FileSystemProvider crear(String modo) {
        return switch (modo == null ? "local" : modo.toLowerCase()) {
            case "ftp" -> {
                FtpFileSystemProvider ftp = new FtpFileSystemProvider(
                        config.get("ftp.host"),
                        config.getInt("ftp.puerto", 21),
                        config.get("ftp.usuario"),
                        config.getDescifrado("ftp.clave"),
                        config.get("ftp.cifrado", FtpFileSystemProvider.CIFRADO_NINGUNO));
                ftp.conectar();
                yield ftp;
            }
            case "sftp" -> {
                String rutaLlave = config.get("sftp.llave-privada");
                SftpFileSystemProvider sftp = new SftpFileSystemProvider(
                        config.get("sftp.host"),
                        config.getInt("sftp.puerto", 22),
                        config.get("sftp.usuario"),
                        config.getDescifrado("sftp.clave"),
                        rutaLlave == null || rutaLlave.isBlank() ? null : Path.of(rutaLlave),
                        config.getDescifrado("sftp.llave-passphrase"),
                        rutas.directorioConfig().resolve("known_hosts"));
                sftp.conectar();
                yield sftp;
            }
            default -> new LocalFileSystemProvider();
        };
    }
}
