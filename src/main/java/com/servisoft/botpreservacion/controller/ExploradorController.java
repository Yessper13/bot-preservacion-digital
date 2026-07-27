package com.servisoft.botpreservacion.controller;

import com.servisoft.botpreservacion.filesystem.FileSystemFactory;
import com.servisoft.botpreservacion.filesystem.FileSystemProvider;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /api/explorador?ruta=&modo=local|ftp|sftp (doc §10).
 * El examinador se usa UNICAMENTE en la seleccion inicial de la ruta a analizar
 * (doc §4.1 paso 5). La carpeta preservacion/ nunca se selecciona: el Bot la
 * deriva automaticamente.
 */
@RestController
@RequestMapping("/api")
public class ExploradorController {

    private final FileSystemFactory fileSystems;

    public ExploradorController(FileSystemFactory fileSystems) {
        this.fileSystems = fileSystems;
    }

    @GetMapping("/explorador")
    public Map<String, Object> listar(@RequestParam(required = false) String ruta,
                                      @RequestParam(defaultValue = "local") String modo) {
        try (FileSystemProvider fs = fileSystems.crear(modo)) {
            List<String> carpetas = (ruta == null || ruta.isBlank())
                    ? raices(modo)
                    : fs.listarCarpetas(ruta);
            // La carpeta preservacion/ se oculta del examinador (doc §5.1)
            List<String> visibles = carpetas.stream()
                    .filter(c -> {
                        String nombre = c.replace('\\', '/');
                        nombre = nombre.substring(nombre.lastIndexOf('/') + 1).toLowerCase();
                        return !nombre.equals("preservacion") && !nombre.equals("preservación");
                    })
                    .toList();
            return Map.of("ruta", ruta == null ? "" : ruta, "carpetas", visibles);
        }
    }

    private List<String> raices(String modo) {
        if (!"local".equals(modo)) {
            return List.of("/"); // raiz remota por defecto
        }
        return java.util.Arrays.stream(java.io.File.listRoots())
                .map(java.io.File::getPath)
                .toList();
    }
}
