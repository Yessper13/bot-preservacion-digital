package com.servisoft.botpreservacion.conversion;

import jakarta.activation.DataHandler;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.util.ByteArrayDataSource;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import java.util.Properties;

/**
 * FASE 2 — Construccion de archivos EML (RFC 822) con jakarta.mail (doc §6, §8.2).
 * Usado por CorreoConversor (MSG) y AlmacenCorreoProcessor (PST/OST).
 * Los adjuntos quedan EMBEBIDOS en el EML: el mensaje preservado es autocontenido.
 */
final class EmlEscritor {

    record Adjunto(String nombre, byte[] datos) { }

    private EmlEscritor() {
    }

    static void escribir(Path destino, String de, String para, String asunto,
                         Date fecha, String cuerpoTexto, String cuerpoHtml,
                         List<Adjunto> adjuntos) throws Exception {
        MimeMessage mensaje = new MimeMessage(Session.getInstance(new Properties()));
        if (de != null && !de.isBlank()) {
            try {
                mensaje.setFrom(new InternetAddress(de, false));
            } catch (Exception e) {
                mensaje.setHeader("From", de); // direccion no estricta: se conserva literal
            }
        }
        if (para != null && !para.isBlank()) {
            mensaje.setHeader("To", para);
        }
        mensaje.setSubject(asunto == null ? "(sin asunto)" : asunto, "UTF-8");
        mensaje.setSentDate(fecha == null ? new Date(0) : fecha);

        MimeMultipart multipart = new MimeMultipart("mixed");

        MimeBodyPart cuerpo = new MimeBodyPart();
        if (cuerpoHtml != null && !cuerpoHtml.isBlank()) {
            cuerpo.setContent(cuerpoHtml, "text/html; charset=UTF-8");
        } else {
            cuerpo.setText(cuerpoTexto == null ? "" : cuerpoTexto, "UTF-8");
        }
        multipart.addBodyPart(cuerpo);

        if (adjuntos != null) {
            for (Adjunto adjunto : adjuntos) {
                MimeBodyPart parte = new MimeBodyPart();
                parte.setDataHandler(new DataHandler(
                        new ByteArrayDataSource(adjunto.datos(), "application/octet-stream")));
                parte.setFileName(adjunto.nombre() == null ? "adjunto.bin" : adjunto.nombre());
                multipart.addBodyPart(parte);
            }
        }
        mensaje.setContent(multipart);

        try (OutputStream salida = Files.newOutputStream(destino)) {
            mensaje.writeTo(salida);
        }
    }

    /** Copia texto RFC822 ya existente (mensajes de un MBOX) a un archivo .eml. */
    static void escribirCrudo(Path destino, String contenidoRfc822) throws Exception {
        Files.writeString(destino, contenidoRfc822, java.nio.charset.StandardCharsets.UTF_8);
    }
}
