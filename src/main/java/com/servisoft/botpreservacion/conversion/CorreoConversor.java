package com.servisoft.botpreservacion.conversion;

import com.servisoft.botpreservacion.model.ResultadoConversion;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.hsmf.MAPIMessage;
import org.apache.poi.hsmf.datatypes.AttachmentChunks;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * FASE 2 — Correo individual: MSG (Outlook) -> EML (RFC 822) con POI-HSMF (doc §6, §8.2).
 * Los adjuntos quedan embebidos en el EML (mensaje autocontenido).
 *
 * Los almacenes multi-mensaje (PST/OST/MBOX) NO pasan por aqui: los maneja
 * AlmacenCorreoProcessor como paquete (un .eml por mensaje).
 *
 * PENDIENTE (doc §16.6): conversion independiente de cada adjunto a su formato
 * de preservacion, cuando se defina como registrar N archivos internos en BD.
 */
@Component
@Order(5)
public class CorreoConversor implements Conversor {

    @Override
    public boolean soporta(String mime) {
        return "application/vnd.ms-outlook".equals(mime); // solo MSG individual
    }

    @Override
    public boolean disponible() {
        return true; // POI-HSMF va en el classpath
    }

    @Override
    public String nombreYVersion() {
        return "Conversor de correo MSG (POI-HSMF)";
    }

    @Override
    public String extensionDestino(String mimeDetectado) {
        return ".eml";
    }

    @Override
    public ResultadoConversion convertir(Path origen, Path destinoTemporal) {
        long inicio = System.currentTimeMillis();
        try (MAPIMessage msg = new MAPIMessage(origen.toFile())) {
            msg.setReturnNullOnMissingChunk(true);

            List<EmlEscritor.Adjunto> adjuntos = new ArrayList<>();
            for (AttachmentChunks chunk : msg.getAttachmentFiles()) {
                if (chunk.getAttachData() != null) {
                    String nombre = chunk.getAttachLongFileName() != null
                            ? chunk.getAttachLongFileName().getValue()
                            : (chunk.getAttachFileName() != null
                                    ? chunk.getAttachFileName().getValue() : null);
                    adjuntos.add(new EmlEscritor.Adjunto(nombre, chunk.getAttachData().getValue()));
                }
            }

            EmlEscritor.escribir(destinoTemporal,
                    valor(msg.getDisplayFrom()),
                    valor(msg.getDisplayTo()),
                    valor(msg.getSubject()),
                    msg.getMessageDate() == null ? null : msg.getMessageDate().getTime(),
                    cuerpoTexto(msg),
                    cuerpoHtml(msg),
                    adjuntos);

            return new ResultadoConversion(true, null, "EML (RFC 822)", null, null, null,
                    0, 0, "BOT-BARRIDO 1.0 + " + nombreYVersion(),
                    Instant.now(), System.currentTimeMillis() - inicio, null);
        } catch (Exception e) {
            return ResultadoConversion.fallido("correo-msg",
                    "Error convirtiendo MSG a EML: " + e.getMessage());
        }
    }

    private static String valor(String v) {
        return v;
    }

    private static String cuerpoTexto(MAPIMessage msg) {
        try {
            return msg.getTextBody();
        } catch (Exception e) {
            return null;
        }
    }

    private static String cuerpoHtml(MAPIMessage msg) {
        try {
            return msg.getHtmlBody();
        } catch (Exception e) {
            return null;
        }
    }
}
