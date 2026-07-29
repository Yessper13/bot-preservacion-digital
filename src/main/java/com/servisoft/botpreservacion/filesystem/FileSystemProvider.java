package com.servisoft.botpreservacion.filesystem;

import java.nio.file.Path;
import java.util.List;

/**
 * Abstraccion de acceso al repositorio de archivos (doc §9).
 * Implementaciones: local (java.nio), FTP (Commons Net) y SFTP (sshj).
 */
public interface FileSystemProvider extends AutoCloseable {

    String NOMBRE_CARPETA_PRESERVACION = "preservacion"; // sin tilde (doc §5.1)

    /** Subcarpetas de una ruta — alimenta el examinador del frontend (solo seleccion inicial). */
    List<String> listarCarpetas(String ruta);

    /** Escaneo recursivo de archivos, EXCLUYENDO la carpeta preservacion/ (doc §5.1). */
    List<String> escanearArchivos(String rutaRaiz);

    /** Copia el archivo a un temporal local para conversion (remoto) o lo devuelve directo (local). */
    Path traerParaConversion(String rutaArchivo);

    /** Crea (o reutiliza si ya existe) la carpeta preservacion/ bajo la ruta base. Nunca la recrea. */
    String asegurarCarpetaPreservacion(String rutaBase);

    /**
     * Crea (o reutiliza) una carpeta arbitraria dentro del repositorio.
     * Usada por los paquetes de fase 2 (contenedores y almacenes de correo):
     * preservacion/&lt;nombre&gt;_contenido/ (doc §6, §8.2).
     */
    void asegurarCarpeta(String ruta);

    /**
     * Escritura ATOMICA del convertido dentro de preservacion/ (doc §5.1, §9):
     * escribe con nombre temporal, el llamador verifica el hash, y luego se renombra
     * al nombre definitivo. El original nunca se toca.
     */
    void subirAtomico(Path archivoLocal, String rutaDestinoFinal);

    /**
     * Elimina un archivo del repositorio. Usado al reemplazar el original in situ
     * cuando el formato de preservacion cambia la extension (doc §5.1 revisado):
     * el convertido ya quedo en el nombre nuevo via subirAtomico, y esto borra el
     * nombre viejo que subirAtomico no toca por ser una ruta distinta.
     */
    void eliminar(String ruta);

    boolean existe(String ruta);

    @Override
    void close();
}
