package com.servisoft.botpreservacion.conversion;

import com.pff.PSTAttachment;
import com.pff.PSTFile;
import com.pff.PSTFolder;
import com.pff.PSTMessage;
import java.io.BufferedReader;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * FASE 2 — Almacenes de correo multi-mensaje: PST / OST / MBOX (doc §6, §8.2).
 * Cada mensaje interno se exporta como un .eml (RFC 822) con sus adjuntos embebidos.
 * PST/OST: java-libpst · MBOX: splitter propio (separador estandar "From ").
 *
 * Se procesan como PAQUETE: un registro en BD por almacen y los .eml en una
 * subcarpeta de preservacion/ (modelo interino, pendiente doc §16.6).
 */
@Component
public class AlmacenCorreoProcessor {

    private static final Set<String> MIMES_PST = Set.of("application/vnd.ms-outlook-pst");
    private static final Set<String> MIMES_MBOX = Set.of("application/mbox");

    public boolean esAlmacen(String mime) {
        return MIMES_PST.contains(mime) || MIMES_MBOX.contains(mime);
    }

    /** Extrae todos los mensajes del almacen como archivos .eml en la carpeta de trabajo. */
    public List<Path> extraerMensajes(Path almacen, String mime, Path carpetaTrabajo) {
        try {
            Files.createDirectories(carpetaTrabajo);
            return MIMES_PST.contains(mime)
                    ? extraerPst(almacen, carpetaTrabajo)
                    : extraerMbox(almacen, carpetaTrabajo);
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo extraer el almacen de correo "
                    + almacen.getFileName() + ": " + e.getMessage(), e);
        }
    }

    // ─── PST / OST (java-libpst) ─────────────────────────────

    private List<Path> extraerPst(Path pst, Path destino) throws Exception {
        List<Path> emls = new ArrayList<>();
        PSTFile archivo = new PSTFile(pst.toFile());
        try {
            recorrerCarpeta(archivo.getRootFolder(), destino, emls);
        } finally {
            archivo.close();
        }
        return emls;
    }

    private void recorrerCarpeta(PSTFolder carpeta, Path destino, List<Path> emls) throws Exception {
        if (carpeta.hasSubfolders()) {
            for (PSTFolder sub : carpeta.getSubFolders()) {
                recorrerCarpeta(sub, destino, emls);
            }
        }
        PSTMessage mensaje = (PSTMessage) carpeta.getNextChild();
        while (mensaje != null) {
            Path eml = destino.resolve("mensaje_" + (emls.size() + 1) + ".eml");
            escribirEmlDesdePst(mensaje, eml);
            emls.add(eml);
            mensaje = (PSTMessage) carpeta.getNextChild();
        }
    }

    private void escribirEmlDesdePst(PSTMessage mensaje, Path eml) throws Exception {
        List<EmlEscritor.Adjunto> adjuntos = new ArrayList<>();
        for (int i = 0; i < mensaje.getNumberOfAttachments(); i++) {
            PSTAttachment adjunto = mensaje.getAttachment(i);
            try (InputStream datos = adjunto.getFileInputStream()) {
                adjuntos.add(new EmlEscritor.Adjunto(
                        adjunto.getLongFilename().isBlank()
                                ? adjunto.getFilename() : adjunto.getLongFilename(),
                        datos.readAllBytes()));
            }
        }
        EmlEscritor.escribir(eml,
                mensaje.getSenderEmailAddress(),
                mensaje.getDisplayTo(),
                mensaje.getSubject(),
                mensaje.getMessageDeliveryTime(),
                mensaje.getBody(),
                mensaje.getBodyHTML(),
                adjuntos);
    }

    // ─── MBOX (splitter por lineas "From ") ──────────────────

    private List<Path> extraerMbox(Path mbox, Path destino) throws Exception {
        List<Path> emls = new ArrayList<>();
        StringBuilder mensajeActual = new StringBuilder();
        try (BufferedReader lector = Files.newBufferedReader(mbox, StandardCharsets.UTF_8)) {
            String linea;
            while ((linea = lector.readLine()) != null) {
                if (linea.startsWith("From ")) { // separador de mensajes del formato mbox
                    volcarMensaje(mensajeActual, destino, emls);
                    mensajeActual.setLength(0);
                    continue; // la linea "From " no forma parte del RFC822
                }
                // Des-escape ">From" -> "From" (convencion mboxo)
                mensajeActual.append(linea.startsWith(">From") ? linea.substring(1) : linea)
                        .append("\r\n");
            }
            volcarMensaje(mensajeActual, destino, emls);
        }
        return emls;
    }

    private void volcarMensaje(StringBuilder mensaje, Path destino, List<Path> emls) throws Exception {
        if (mensaje.toString().isBlank()) {
            return;
        }
        Path eml = destino.resolve("mensaje_" + (emls.size() + 1) + ".eml");
        EmlEscritor.escribirCrudo(eml, mensaje.toString());
        emls.add(eml);
    }
}
