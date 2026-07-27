package com.servisoft.botpreservacion.conversion;

import com.github.junrar.Junrar;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.apache.commons.compress.compressors.gzip.GzipUtils;
import org.springframework.stereotype.Component;

/**
 * FASE 2 — Contenedores ZIP / GZIP / RAR (doc §6, §8.2).
 * Se descomprime y cada archivo interno se procesa segun su tipo de contenido.
 * ZIP/GZIP: Commons Compress · RAR: junrar (solo descompresion, por licencia).
 *
 * Modelo interino de registro en BD (mientras se define doc §16.6): el contenedor
 * genera UN registro en MERT_PRESERVACION_METADATOS y sus internos convertidos
 * quedan en una subcarpeta-paquete dentro de preservacion/.
 */
@Component
public class ContenedorProcessor {

    private static final Set<String> MIMES_ZIP = Set.of("application/zip");
    private static final Set<String> MIMES_GZIP = Set.of("application/gzip", "application/x-gzip");
    private static final Set<String> MIMES_RAR = Set.of("application/x-rar-compressed", "application/vnd.rar");

    public boolean esContenedor(String mime) {
        return MIMES_ZIP.contains(mime) || MIMES_GZIP.contains(mime) || MIMES_RAR.contains(mime);
    }

    /**
     * Extrae el contenedor a la carpeta de trabajo y devuelve los archivos internos.
     * Protegido contra zip-slip: toda entrada debe quedar DENTRO de la carpeta.
     */
    public List<Path> extraer(Path contenedor, String mime, Path carpetaTrabajo) {
        try {
            Files.createDirectories(carpetaTrabajo);
            if (MIMES_ZIP.contains(mime)) {
                return extraerZip(contenedor, carpetaTrabajo);
            }
            if (MIMES_GZIP.contains(mime)) {
                return extraerGzip(contenedor, carpetaTrabajo);
            }
            if (MIMES_RAR.contains(mime)) {
                Junrar.extract(contenedor.toFile(), carpetaTrabajo.toFile());
                return listarArchivos(carpetaTrabajo);
            }
            throw new IllegalArgumentException("Tipo de contenedor no soportado: " + mime);
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo extraer el contenedor "
                    + contenedor.getFileName() + ": " + e.getMessage(), e);
        }
    }

    private List<Path> extraerZip(Path zip, Path destino) throws IOException {
        List<Path> extraidos = new ArrayList<>();
        try (ZipArchiveInputStream entrada =
                     new ZipArchiveInputStream(Files.newInputStream(zip))) {
            ZipArchiveEntry entradaZip;
            while ((entradaZip = entrada.getNextEntry()) != null) {
                if (entradaZip.isDirectory()) {
                    continue;
                }
                Path archivo = destino.resolve(entradaZip.getName()).normalize();
                if (!archivo.startsWith(destino)) {
                    throw new IOException("Entrada insegura (zip-slip): " + entradaZip.getName());
                }
                Files.createDirectories(archivo.getParent());
                Files.copy(entrada, archivo);
                extraidos.add(archivo);
            }
        }
        return extraidos;
    }

    private List<Path> extraerGzip(Path gz, Path destino) throws IOException {
        // GZIP comprime UN solo archivo: se recupera el nombre original sin .gz
        String nombre = GzipUtils.getUncompressedFileName(gz.getFileName().toString());
        Path archivo = destino.resolve(nombre);
        try (InputStream entrada = new GzipCompressorInputStream(Files.newInputStream(gz))) {
            Files.copy(entrada, archivo);
        }
        return List.of(archivo);
    }

    private List<Path> listarArchivos(Path carpeta) throws IOException {
        try (Stream<Path> s = Files.walk(carpeta)) {
            return s.filter(Files::isRegularFile).toList();
        }
    }
}
