package com.servisoft.botpreservacion.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.springframework.stereotype.Service;

/**
 * Carga y persistencia de config/bot-config.properties (doc §12).
 * El archivo se crea en el primer guardado desde el wizard del frontend.
 * Si no existe o la conexion BD falla, el frontend fuerza el wizard (doc §4.1 paso 3).
 */
@Service
public class BotConfigService {

    private static final String NOMBRE_ARCHIVO = "bot-config.properties";

    private final RutasAplicacion rutas;
    private final CifradoService cifrado;
    private final Properties propiedades = new Properties();

    public BotConfigService(RutasAplicacion rutas, CifradoService cifrado) {
        this.rutas = rutas;
        this.cifrado = cifrado;
        cargar();
    }

    public synchronized void cargar() {
        Path archivo = rutas.directorioConfig().resolve(NOMBRE_ARCHIVO);
        propiedades.clear();
        if (Files.exists(archivo)) {
            try (InputStream in = Files.newInputStream(archivo)) {
                propiedades.load(in);
            } catch (IOException e) {
                throw new IllegalStateException("No se pudo leer " + archivo, e);
            }
        }
    }

    public synchronized void guardar() {
        Path dir = rutas.directorioConfig();
        try {
            Files.createDirectories(dir);
            try (OutputStream out = Files.newOutputStream(dir.resolve(NOMBRE_ARCHIVO))) {
                propiedades.store(out, "Bot de Barrido de Preservacion Digital - configuracion local");
            }
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo guardar la configuracion", e);
        }
    }

    public boolean bdConfigurada() {
        return get("bd.url") != null && !get("bd.url").isBlank();
    }

    public String get(String clave)                    { return propiedades.getProperty(clave); }
    public String get(String clave, String porDefecto) { return propiedades.getProperty(clave, porDefecto); }

    public void set(String clave, String valor) { propiedades.setProperty(clave, valor); }

    /** Guarda un valor sensible cifrado (claves de BD, FTP, SFTP — doc §12). */
    public void setCifrado(String clave, String valorPlano) {
        propiedades.setProperty(clave, cifrado.cifrar(valorPlano));
    }

    /** Lee un valor sensible, descifrandolo si esta como ENC(...). */
    public String getDescifrado(String clave) {
        return cifrado.descifrar(propiedades.getProperty(clave));
    }

    public int getInt(String clave, int porDefecto) {
        String v = propiedades.getProperty(clave);
        return v == null || v.isBlank() ? porDefecto : Integer.parseInt(v.trim());
    }
}
