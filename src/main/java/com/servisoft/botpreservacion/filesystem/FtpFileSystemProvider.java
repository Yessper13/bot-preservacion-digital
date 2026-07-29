package com.servisoft.botpreservacion.filesystem;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.net.ftp.FTP;
import org.apache.commons.net.ftp.FTPClient;
import org.apache.commons.net.ftp.FTPFile;
import org.apache.commons.net.ftp.FTPSClient;

/**
 * FASE 1 — Acceso remoto por FTP con Apache Commons Net (doc §9).
 * Cifrado configurable (estilo WinSCP): ninguno | explicito (FTPES, TLS sobre el
 * puerto 21) | implicito (FTPS, normalmente puerto 990).
 * Modo pasivo por defecto; la conversion ocurre sobre copias temporales locales;
 * escritura atomica: subir con nombre temporal -> verificar tamano -> rename remoto.
 */
public class FtpFileSystemProvider implements FileSystemProvider {

    /** Valores del selector de cifrado del frontend. */
    public static final String CIFRADO_NINGUNO = "ninguno";
    public static final String CIFRADO_EXPLICITO = "explicito";
    public static final String CIFRADO_IMPLICITO = "implicito";

    private final String host;
    private final int puerto;
    private final String usuario;
    private final String clave;
    private final String cifrado;
    private FTPClient cliente;

    public FtpFileSystemProvider(String host, int puerto, String usuario, String clave,
                                 String cifrado) {
        this.host = host;
        this.puerto = puerto;
        this.usuario = usuario;
        this.clave = clave;
        this.cifrado = cifrado == null || cifrado.isBlank() ? CIFRADO_NINGUNO : cifrado;
    }

    /** Conecta y autentica. Usado tambien por POST /api/config/ftp/probar. */
    public void conectar() {
        try {
            switch (cifrado) {
                case CIFRADO_EXPLICITO -> cliente = new FTPSClient(false); // FTPES: AUTH TLS tras conectar
                case CIFRADO_IMPLICITO -> cliente = new FTPSClient(true);  // FTPS: TLS desde el socket
                default -> cliente = new FTPClient();
            }
            cliente.connect(host, puerto);
            if (!cliente.login(usuario, clave)) {
                throw new IllegalStateException("Credenciales FTP invalidas para " + usuario + "@" + host);
            }
            if (cliente instanceof FTPSClient seguro) {
                seguro.execPBSZ(0);
                seguro.execPROT("P"); // canal de datos tambien cifrado
            }
            cliente.enterLocalPassiveMode(); // amigable con firewalls (doc §9)
            cliente.setFileType(FTP.BINARY_FILE_TYPE);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo conectar por FTP"
                    + (CIFRADO_NINGUNO.equals(cifrado) ? "" : " (" + cifrado + ")")
                    + " a " + host + ":" + puerto, e);
        }
    }

    @Override
    public List<String> listarCarpetas(String ruta) {
        try {
            List<String> carpetas = new ArrayList<>();
            for (FTPFile f : cliente.listFiles(ruta)) {
                if (f.isDirectory() && !".".equals(f.getName()) && !"..".equals(f.getName())) {
                    carpetas.add(unir(ruta, f.getName()));
                }
            }
            carpetas.sort(String::compareTo);
            return carpetas;
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo listar por FTP: " + ruta, e);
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
            for (FTPFile f : cliente.listFiles(dir)) {
                if (".".equals(f.getName()) || "..".equals(f.getName())) {
                    continue;
                }
                String ruta = unir(dir, f.getName());
                if (f.isDirectory()) {
                    if (!esCarpetaPreservacion(f.getName())) { // exclusion doc §5.1
                        escanearRecursivo(ruta, acumulado);
                    }
                } else if (f.isFile()) {
                    acumulado.add(ruta);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Fallo el escaneo FTP en " + dir, e);
        }
    }

    @Override
    public Path traerParaConversion(String rutaArchivo) {
        try {
            String nombre = rutaArchivo.substring(rutaArchivo.lastIndexOf('/') + 1);
            Path temporal = Files.createTempDirectory("bot_ftp_").resolve(nombre);
            try (OutputStream out = Files.newOutputStream(temporal)) {
                if (!cliente.retrieveFile(rutaArchivo, out)) {
                    throw new IllegalStateException("El servidor FTP rechazo la descarga de " + rutaArchivo);
                }
            }
            return temporal;
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo descargar por FTP: " + rutaArchivo, e);
        }
    }

    @Override
    public String asegurarCarpetaPreservacion(String rutaBase) {
        try {
            String carpeta = unir(rutaBase, NOMBRE_CARPETA_PRESERVACION);
            if (cliente.changeWorkingDirectory(carpeta)) {
                return carpeta; // ya existia (creada por Mercurio/CRONOS): se reutiliza (doc §5.1)
            }
            if (!cliente.makeDirectory(carpeta)) {
                throw new IllegalStateException("No se pudo crear la carpeta " + carpeta);
            }
            return carpeta;
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo asegurar preservacion/ bajo " + rutaBase, e);
        }
    }

    @Override
    public void asegurarCarpeta(String ruta) {
        try {
            if (cliente.changeWorkingDirectory(ruta)) {
                return; // ya existe
            }
            // Crear segmento a segmento (makeDirectory no es recursivo en FTP)
            String[] segmentos = ruta.replace('\\', '/').split("/");
            StringBuilder acumulada = new StringBuilder(ruta.startsWith("/") ? "/" : "");
            for (String segmento : segmentos) {
                if (segmento.isBlank()) {
                    continue;
                }
                acumulada.append(segmento).append('/');
                if (!cliente.changeWorkingDirectory(acumulada.toString())) {
                    cliente.makeDirectory(acumulada.toString());
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo crear la carpeta FTP " + ruta, e);
        }
    }

    @Override
    public void subirAtomico(Path archivoLocal, String rutaDestinoFinal) {
        String temporalRemoto = rutaDestinoFinal + ".bot-tmp";
        try {
            try (InputStream in = Files.newInputStream(archivoLocal)) {
                if (!cliente.storeFile(temporalRemoto, in)) {
                    throw new IllegalStateException("El servidor FTP rechazo la subida de " + temporalRemoto);
                }
            }
            // Verificacion de tamano antes del rename definitivo (doc §9)
            long esperado = Files.size(archivoLocal);
            FTPFile[] subido = cliente.listFiles(temporalRemoto);
            if (subido.length == 0 || subido[0].getSize() != esperado) {
                cliente.deleteFile(temporalRemoto);
                throw new IllegalStateException("Verificacion de tamano fallida al subir " + rutaDestinoFinal);
            }
            if (!cliente.rename(temporalRemoto, rutaDestinoFinal)) {
                cliente.deleteFile(temporalRemoto);
                throw new IllegalStateException("No se pudo renombrar al definitivo " + rutaDestinoFinal);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Fallo la subida atomica FTP a " + rutaDestinoFinal, e);
        }
    }

    @Override
    public void eliminar(String ruta) {
        try {
            cliente.deleteFile(ruta);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo eliminar por FTP: " + ruta, e);
        }
    }

    @Override
    public boolean existe(String ruta) {
        try {
            return cliente.listFiles(ruta).length > 0 || cliente.changeWorkingDirectory(ruta);
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public void close() {
        if (cliente != null && cliente.isConnected()) {
            try {
                cliente.logout();
                cliente.disconnect();
            } catch (IOException ignorada) {
                // cierre silencioso
            }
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
