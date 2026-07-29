package com.servisoft.botpreservacion.filesystem;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.stream.Stream;

/**
 * Acceso al sistema de archivos local con java.nio (doc §9).
 */
public class LocalFileSystemProvider implements FileSystemProvider {

    @Override
    public List<String> listarCarpetas(String ruta) {
        try (Stream<Path> s = Files.list(Path.of(ruta))) {
            return s.filter(Files::isDirectory)
                    .map(Path::toString)
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo listar " + ruta, e);
        }
    }

    @Override
    public List<String> escanearArchivos(String rutaRaiz) {
        try (Stream<Path> s = Files.walk(Path.of(rutaRaiz))) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> !estaEnCarpetaPreservacion(p))
                    .map(Path::toString)
                    .toList();
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo escanear " + rutaRaiz, e);
        }
    }

    @Override
    public Path traerParaConversion(String rutaArchivo) {
        return Path.of(rutaArchivo); // acceso directo en modo local
    }

    @Override
    public String asegurarCarpetaPreservacion(String rutaBase) {
        // TODO doc §5.1: detectar variante con tilde ("preservación") y reutilizarla si existe
        Path carpeta = Path.of(rutaBase).resolve(NOMBRE_CARPETA_PRESERVACION);
        try {
            Files.createDirectories(carpeta);
            return carpeta.toString();
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo crear " + carpeta, e);
        }
    }

    @Override
    public void asegurarCarpeta(String ruta) {
        try {
            Files.createDirectories(Path.of(ruta));
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo crear " + ruta, e);
        }
    }

    @Override
    public void subirAtomico(Path archivoLocal, String rutaDestinoFinal) {
        Path destino = Path.of(rutaDestinoFinal);
        try {
            Files.move(archivoLocal, destino,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("Fallo el movimiento atomico a " + destino, e);
        }
    }

    @Override
    public void eliminar(String ruta) {
        try {
            Files.deleteIfExists(Path.of(ruta));
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo eliminar " + ruta, e);
        }
    }

    @Override
    public boolean existe(String ruta) {
        return Files.exists(Path.of(ruta));
    }

    @Override
    public void close() {
        // sin recursos que liberar en modo local
    }

    private boolean estaEnCarpetaPreservacion(Path p) {
        for (Path parte : p) {
            String nombre = parte.toString().toLowerCase();
            if (nombre.equals(NOMBRE_CARPETA_PRESERVACION) || nombre.equals("preservación")) {
                return true;
            }
        }
        return false;
    }
}
