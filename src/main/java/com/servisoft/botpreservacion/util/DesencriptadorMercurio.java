package com.servisoft.botpreservacion.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/**
 * Replica EXACTA del algoritmo de co.com.servisoft.mercurio.EncriptarDocumento
 * .Desencriptar(String) de Mercurio SED — es el metodo que el propio codigo de
 * Mercurio (clase Correo.java, bloque comentado que lee
 * MERT_CONFIG_CORREO_NOTIFICACION) usa para descifrar la columna CLAVE.
 *
 * Esquema: DESede (Triple DES) en modo ECB con PKCS5Padding. La llave de 24
 * bytes se deriva con MD5 sobre la cadena fija "mercuriomercuriomerc"
 * (el digest MD5 de 16 bytes se rellena con Arrays.copyOf a 24 bytes).
 * El texto cifrado llega codificado en Base64 estandar.
 *
 * Fuente verificada: mercurio_sed/src/java/co/com/servisoft/mercurio/EncriptarDocumento.java
 */
public final class DesencriptadorMercurio {

    private static final String SECRET_KEY = "mercuriomercuriomerc";
    private static final String ESQUEMA = "DESede";

    private DesencriptadorMercurio() {
    }

    /** Descifra un valor codificado por Mercurio (ej. CLAVE de MERT_CONFIG_CORREO_NOTIFICACION). */
    public static String desencriptar(String textoEncriptado) {
        try {
            byte[] mensaje = Base64.getDecoder().decode(textoEncriptado.trim());

            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(SECRET_KEY.getBytes(StandardCharsets.UTF_8));
            byte[] keyBytes = Arrays.copyOf(digest, 24); // 16 bytes MD5 + relleno con ceros

            SecretKey key = new SecretKeySpec(keyBytes, ESQUEMA);
            Cipher cipher = Cipher.getInstance(ESQUEMA);
            cipher.init(Cipher.DECRYPT_MODE, key);

            byte[] textoPlano = cipher.doFinal(mensaje);
            return new String(textoPlano, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "No se pudo desencriptar el valor con el esquema de Mercurio (DESede)", e);
        }
    }
}
