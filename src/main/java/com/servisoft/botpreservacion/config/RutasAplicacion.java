package com.servisoft.botpreservacion.config;

import java.nio.file.Path;
import org.springframework.boot.system.ApplicationHome;
import org.springframework.stereotype.Component;

/**
 * Resuelve las rutas base de la aplicacion RELATIVAS AL DIRECTORIO DEL JAR,
 * nunca al working directory (doc §8.1).
 */
@Component
public class RutasAplicacion {

    private final Path base;

    public RutasAplicacion() {
        // ApplicationHome resuelve el JAR anidado de Spring Boot. Desde ahi se sube
        // hasta encontrar la raiz real del paquete (la carpeta que contiene
        // conversores/ o config/), lo que cubre produccion (JAR junto a conversores/)
        // y desarrollo (target/ o target/classes/).
        this.base = buscarBase(new ApplicationHome(RutasAplicacion.class).getDir().toPath());
    }

    private static Path buscarBase(Path inicio) {
        Path actual = inicio;
        for (int i = 0; i < 4 && actual != null; i++) {
            if (java.nio.file.Files.isDirectory(actual.resolve("conversores"))
                    || java.nio.file.Files.isDirectory(actual.resolve("config"))) {
                return actual;
            }
            actual = actual.getParent();
        }
        return inicio;
    }

    /** Directorio donde reside el JAR (o la raiz del proyecto en desarrollo). */
    public Path directorioBase() {
        return base;
    }

    public Path directorioConfig()     { return directorioBase().resolve("config"); }
    public Path directorioCheckpoint() { return directorioBase().resolve("checkpoint"); }

    /** conversores/win o conversores/linux segun el SO detectado (doc §8.1). */
    public Path directorioConversores() {
        String so = System.getProperty("os.name").toLowerCase().contains("win") ? "win" : "linux";
        return directorioBase().resolve("conversores").resolve(so);
    }

    public boolean esWindows() {
        return System.getProperty("os.name").toLowerCase().contains("win");
    }
}
