package com.servisoft.botpreservacion.conversion;

import java.io.IOException;
import java.nio.file.Path;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.stereotype.Service;

/**
 * Deteccion de firma digital embebida en PDF con Apache PDFBox (regla: los PDF
 * firmados NO se tocan — se preservan tal cual, solo se documenta su hash;
 * ver BarridoService.procesarUno). No distingue firma de aprobacion vs. de
 * certificacion (DocMDP): cualquier firma embebida activa la regla.
 */
@Service
public class PdfFirmaService {

    public boolean tieneFirmaDigital(Path pdf) {
        try (PDDocument documento = PDDocument.load(pdf.toFile())) {
            return !documento.getSignatureDictionaries().isEmpty();
        } catch (IOException e) {
            // No se pudo analizar (ej. cifrado, corrupto): no se asume firma, el
            // flujo normal de conversion dara el error correspondiente despues.
            return false;
        }
    }
}
