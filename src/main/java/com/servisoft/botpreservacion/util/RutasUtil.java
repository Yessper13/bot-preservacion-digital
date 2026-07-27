package com.servisoft.botpreservacion.util;

import java.util.List;

/**
 * Resolucion de la ruta base a la que pertenece un archivo (analisis multi-ruta):
 * el prefijo mas largo que coincida. Usado por el analisis (desglose por ruta)
 * y por el barrido (carpeta preservacion/ de cada ruta).
 */
public final class RutasUtil {

    private RutasUtil() {
    }

    public static String rutaBaseDe(String rutaArchivo, List<String> rutasBase) {
        String archivo = rutaArchivo.replace('\\', '/').toLowerCase();
        String mejor = null;
        for (String base : rutasBase) {
            String normalizada = base.replace('\\', '/').toLowerCase();
            if (!normalizada.endsWith("/")) {
                normalizada = normalizada + "/";
            }
            if (archivo.startsWith(normalizada)
                    && (mejor == null || base.length() > mejor.length())) {
                mejor = base;
            }
        }
        if (mejor != null) {
            return mejor;
        }
        String natural = rutaArchivo.replace('\\', '/');
        int barra = natural.lastIndexOf('/');
        return barra > 0 ? rutaArchivo.substring(0, barra) : rutaArchivo;
    }
}
