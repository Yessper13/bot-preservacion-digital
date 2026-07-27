package com.servisoft.botpreservacion.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.Yaml;

/**
 * Tabla de correspondencia de formatos — config/formatos.yml (doc §6).
 * Vive FUERA del codigo por criterio de mantenibilidad del requerimiento:
 * se puede ajustar sin recompilar ni redesplegar.
 */
@Service
public class FormatosConfigService {

    private static final String NOMBRE_ARCHIVO = "formatos.yml";

    private final RutasAplicacion rutas;
    private volatile Map<String, Object> tabla = Collections.emptyMap();

    public FormatosConfigService(RutasAplicacion rutas) {
        this.rutas = rutas;
        recargar();
    }

    @SuppressWarnings("unchecked")
    public synchronized void recargar() {
        Path archivo = rutas.directorioConfig().resolve(NOMBRE_ARCHIVO);
        if (!Files.exists(archivo)) {
            tabla = Collections.emptyMap();
            return;
        }
        try (InputStream in = Files.newInputStream(archivo)) {
            Object cargado = new Yaml().load(in);
            tabla = cargado instanceof Map ? (Map<String, Object>) cargado : Collections.emptyMap();
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo leer " + archivo, e);
        }
    }

    /** Tabla completa (familias -> entrada/destino/parametros). */
    public Map<String, Object> tabla() {
        return tabla;
    }

    // TODO: metodos tipados — destinoPara(String mime), flavourPdfa(), destinoRaster()
    //       (pendientes 1 y 2 del doc §16: valores por defecto de PDF/A y raster)
}
