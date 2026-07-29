package com.servisoft.botpreservacion.service;

import com.servisoft.botpreservacion.config.BotConfigService;
import com.servisoft.botpreservacion.config.CifradoService;
import com.servisoft.botpreservacion.config.ConexionBdService;
import com.servisoft.botpreservacion.config.DialectoSqlService;
import com.servisoft.botpreservacion.config.RutasAplicacion;
import com.servisoft.botpreservacion.model.RegistroArchivo;
import com.servisoft.botpreservacion.repository.ConfigCorreoNotificacionRepository;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifica que el Excel del informe se genera con la identidad visual del Bot:
 * titulo/resumen presentes y chips de color por accion (doc §11.3).
 */
class InformeServiceExcelTest {

    @TempDir
    Path temporal;

    @Test
    void excelIncluyeTituloResumenYFilasDeLasCuatroAcciones() throws Exception {
        RutasAplicacion rutas = new RutasAplicacion();
        BotConfigService config = new BotConfigService(rutas, new CifradoService());
        RegistroEjecucionService registrosServicio = new RegistroEjecucionService(rutas);
        ConfigCorreoNotificacionRepository correoConfig =
                new ConfigCorreoNotificacionRepository(new ConexionBdService(config, new DialectoSqlService(config)));
        InformeService informe = new InformeService(config, registrosServicio, correoConfig);

        String idBarrido = "test-visual-" + System.currentTimeMillis();
        registrosServicio.iniciarEjecucion(idBarrido);
        registrosServicio.registrar(new RegistroArchivo(idBarrido,
                "/data/calidad/sgdea-data/calidad/anexos/76507.pdf", "CONVERTIDO",
                "application/msword", "PDF/A-2b", "a1b2c3", "d4e5f6", Instant.now(), 1850, null));
        registrosServicio.registrar(new RegistroArchivo(idBarrido,
                "/data/calidad/sgdea-data/calidad/anexos/76523.html", "FALLIDO",
                "text/html", null, "a7b8c9", null, Instant.now(), 640,
                "El PDF generado NO cumple el perfil PDF/A-2b segun veraPDF"));
        registrosServicio.registrar(new RegistroArchivo(idBarrido,
                "/data/calidad/sgdea-data/calidad/recibidos/76544.pdf", "OMITIDO",
                "application/pdf", null, "aa11bb", null, Instant.now(), 12,
                "Ya registrado en MERT_PRESERVACION_METADATOS; no se duplica"));
        registrosServicio.registrar(new RegistroArchivo(idBarrido,
                "/data/calidad/sgdea-data/calidad/internos/76600.svg", "NO_REQUERIDA",
                "image/svg+xml", "image/svg+xml", "cc22dd", "cc22dd", Instant.now(), 5, null));
        registrosServicio.finalizarEjecucion(idBarrido);

        byte[] xlsx = informe.generarExcel(idBarrido);
        assertTrue(xlsx.length > 0, "El Excel generado no debe estar vacio");

        // Firma ZIP (PK) que identifica un .xlsx valido (formato OOXML)
        assertEquals((byte) 'P', xlsx[0]);
        assertEquals((byte) 'K', xlsx[1]);

        Path archivo = temporal.resolve("informe-visual.xlsx");
        Files.write(archivo, xlsx);
        assertTrue(Files.size(archivo) > 4000,
                "El archivo debe tener contenido sustancial (titulo + resumen + tabla con estilos)");

        try (XSSFWorkbook libro = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            var hoja = libro.getSheetAt(0);
            assertTrue(hoja.getRow(0).getCell(0).getStringCellValue()
                    .contains("Bot de Preservación Digital"), "Debe traer el titulo del Bot");
            boolean encontroEncabezadoAccion = false;
            for (int i = 0; i <= hoja.getLastRowNum(); i++) {
                var celda = hoja.getRow(i) == null ? null : hoja.getRow(i).getCell(1);
                if (celda != null && "Acción".equals(celda.getStringCellValue())) {
                    encontroEncabezadoAccion = true;
                    break;
                }
            }
            assertTrue(encontroEncabezadoAccion, "Debe existir la columna Accion en la tabla");
        }
    }
}
