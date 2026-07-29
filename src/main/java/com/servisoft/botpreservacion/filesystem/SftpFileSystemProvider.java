package com.servisoft.botpreservacion.filesystem;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.schmizz.sshj.SSHClient;
import net.schmizz.sshj.sftp.FileMode;
import net.schmizz.sshj.sftp.RemoteResourceInfo;
import net.schmizz.sshj.sftp.SFTPClient;
import net.schmizz.sshj.transport.verification.PromiscuousVerifier;
import net.schmizz.sshj.xfer.FileSystemFile;

/**
 * FASE 1 — Acceso remoto por SFTP con sshj (doc §9): canal cifrado sobre SSH, puerto 22.
 * - Autenticacion por usuario/clave O llave privada SSH (passphrase opcional).
 * - Host key: se carga config/known_hosts si existe; en la primera conexion se
 *   acepta y DEBE endurecerse guardando la huella (TODO abajo).
 * - Conversion sobre copias temporales locales; escritura atomica put+rename.
 */
public class SftpFileSystemProvider implements FileSystemProvider {

    private final String host;
    private final int puerto;
    private final String usuario;
    private final String clave;
    private final Path llavePrivada;
    private final String llavePassphrase;
    private final Path archivoKnownHosts;

    private SSHClient ssh;
    private SFTPClient sftp;

    public SftpFileSystemProvider(String host, int puerto, String usuario,
                                  String clave, Path llavePrivada, String llavePassphrase,
                                  Path archivoKnownHosts) {
        this.host = host;
        this.puerto = puerto;
        this.usuario = usuario;
        this.clave = clave;
        this.llavePrivada = llavePrivada;
        this.llavePassphrase = llavePassphrase;
        this.archivoKnownHosts = archivoKnownHosts;
    }

    /** Conecta, verifica host key y autentica. Usado por POST /api/config/sftp/probar. */
    public void conectar() {
        try {
            ssh = new SSHClient();
            if (archivoKnownHosts != null && Files.exists(archivoKnownHosts)) {
                ssh.loadKnownHosts(archivoKnownHosts.toFile());
            } else {
                // Primera conexion: se acepta el host key.
                // TODO doc §9: persistir la huella en config/known_hosts y verificarla despues
                ssh.addHostKeyVerifier(new PromiscuousVerifier());
            }
            ssh.connect(host, puerto);
            if (llavePrivada != null) {
                var kp = (llavePassphrase == null || llavePassphrase.isBlank())
                        ? ssh.loadKeys(llavePrivada.toString())
                        : ssh.loadKeys(llavePrivada.toString(), llavePassphrase);
                ssh.authPublickey(usuario, kp);
            } else {
                ssh.authPassword(usuario, clave);
            }
            sftp = ssh.newSFTPClient();
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo conectar por SFTP a " + host + ":" + puerto, e);
        }
    }

    @Override
    public List<String> listarCarpetas(String ruta) {
        try {
            List<String> carpetas = new ArrayList<>();
            for (RemoteResourceInfo info : sftp.ls(ruta)) {
                if (info.isDirectory()) {
                    carpetas.add(info.getPath());
                }
            }
            carpetas.sort(String::compareTo);
            return carpetas;
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo listar por SFTP: " + ruta, e);
        }
    }

    @Override
    public List<String> escanearArchivos(String rutaRaiz) {
        List<String> archivos = new ArrayList<>();
        escanearRecursivo(rutaRaiz, archivos);
        return archivos;
    }

    private void escanearRecursivo(String dir, List<String> acumulado) {
        try {
            for (RemoteResourceInfo info : sftp.ls(dir)) {
                if (info.isDirectory()) {
                    if (!esCarpetaPreservacion(info.getName())) { // exclusion doc §5.1
                        escanearRecursivo(info.getPath(), acumulado);
                    }
                } else if (info.getAttributes().getType() == FileMode.Type.REGULAR) {
                    acumulado.add(info.getPath());
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Fallo el escaneo SFTP en " + dir, e);
        }
    }

    @Override
    public Path traerParaConversion(String rutaArchivo) {
        try {
            String nombre = rutaArchivo.substring(rutaArchivo.lastIndexOf('/') + 1);
            Path temporal = Files.createTempDirectory("bot_sftp_").resolve(nombre);
            sftp.get(rutaArchivo, new FileSystemFile(temporal.toFile()));
            return temporal;
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo descargar por SFTP: " + rutaArchivo, e);
        }
    }

    @Override
    public String asegurarCarpetaPreservacion(String rutaBase) {
        try {
            String carpeta = unir(rutaBase, NOMBRE_CARPETA_PRESERVACION);
            if (sftp.statExistence(carpeta) == null) {
                sftp.mkdirs(carpeta);
            } // si ya existia (Mercurio/CRONOS): se reutiliza (doc §5.1)
            return carpeta;
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo asegurar preservacion/ bajo " + rutaBase, e);
        }
    }

    @Override
    public void asegurarCarpeta(String ruta) {
        try {
            if (sftp.statExistence(ruta) == null) {
                sftp.mkdirs(ruta);
            }
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo crear la carpeta SFTP " + ruta, e);
        }
    }

    @Override
    public void subirAtomico(Path archivoLocal, String rutaDestinoFinal) {
        String temporalRemoto = rutaDestinoFinal + ".bot-tmp";
        try {
            sftp.put(new FileSystemFile(archivoLocal.toFile()), temporalRemoto);
            // Verificacion de tamano antes del rename definitivo (doc §9)
            long esperado = Files.size(archivoLocal);
            var atributos = sftp.statExistence(temporalRemoto);
            if (atributos == null || atributos.getSize() != esperado) {
                sftp.rm(temporalRemoto);
                throw new IllegalStateException("Verificacion de tamano fallida al subir " + rutaDestinoFinal);
            }
            if (sftp.statExistence(rutaDestinoFinal) != null) {
                sftp.rm(rutaDestinoFinal); // colision previa: se sobreescribe el temporal viejo
            }
            sftp.rename(temporalRemoto, rutaDestinoFinal);
        } catch (IOException e) {
            throw new IllegalStateException("Fallo la subida atomica SFTP a " + rutaDestinoFinal, e);
        }
    }

    @Override
    public void eliminar(String ruta) {
        try {
            sftp.rm(ruta);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo eliminar por SFTP: " + ruta, e);
        }
    }

    @Override
    public boolean existe(String ruta) {
        try {
            return sftp.statExistence(ruta) != null;
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public void close() {
        try {
            if (sftp != null) {
                sftp.close();
            }
            if (ssh != null) {
                ssh.disconnect();
            }
        } catch (IOException ignorada) {
            // cierre silencioso
        }
    }

    private static String unir(String dir, String nombre) {
        return dir.endsWith("/") ? dir + nombre : dir + "/" + nombre;
    }

    private static boolean esCarpetaPreservacion(String nombre) {
        String n = nombre.toLowerCase();
        return n.equals(NOMBRE_CARPETA_PRESERVACION) || n.equals("preservación");
    }
}
