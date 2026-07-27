package com.servisoft.botpreservacion.config;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Service;

/**
 * Cifrado de credenciales en bot-config.properties (doc §12).
 * AES-256/GCM con clave derivada de la maquina (hostname + usuario del SO):
 * el archivo copiado a otra maquina no expone las claves en claro.
 * Formato persistido: ENC(base64(iv + textoCifrado)).
 */
@Service
public class CifradoService {

    private static final String PREFIJO = "ENC(";
    private static final String SUFIJO = ")";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec clave;
    private final SecureRandom aleatorio = new SecureRandom();

    public CifradoService() {
        this.clave = derivarClaveDeMaquina();
    }

    public String cifrar(String textoPlano) {
        if (textoPlano == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            aleatorio.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, clave, new GCMParameterSpec(TAG_BITS, iv));
            byte[] cifrado = cipher.doFinal(textoPlano.getBytes(StandardCharsets.UTF_8));
            byte[] paquete = new byte[iv.length + cifrado.length];
            System.arraycopy(iv, 0, paquete, 0, iv.length);
            System.arraycopy(cifrado, 0, paquete, iv.length, cifrado.length);
            return PREFIJO + Base64.getEncoder().encodeToString(paquete) + SUFIJO;
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo cifrar el valor", e);
        }
    }

    public String descifrar(String valorAlmacenado) {
        if (!estaCifrado(valorAlmacenado)) {
            return valorAlmacenado;
        }
        try {
            byte[] paquete = Base64.getDecoder().decode(
                    valorAlmacenado.substring(PREFIJO.length(), valorAlmacenado.length() - SUFIJO.length()));
            byte[] iv = Arrays.copyOfRange(paquete, 0, IV_BYTES);
            byte[] cifrado = Arrays.copyOfRange(paquete, IV_BYTES, paquete.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, clave, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(cifrado), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "No se pudo descifrar un valor de la configuracion. Si el archivo fue copiado "
                    + "de otra maquina, vuelva a ingresar las credenciales en el wizard.", e);
        }
    }

    public boolean estaCifrado(String valor) {
        return valor != null && valor.startsWith(PREFIJO) && valor.endsWith(SUFIJO);
    }

    private SecretKeySpec derivarClaveDeMaquina() {
        try {
            String hostname;
            try {
                hostname = InetAddress.getLocalHost().getHostName();
            } catch (Exception e) {
                hostname = System.getenv().getOrDefault("COMPUTERNAME",
                        System.getenv().getOrDefault("HOSTNAME", "bot-preservacion"));
            }
            String semilla = "bot-preservacion|" + hostname + "|" + System.getProperty("user.name");
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(semilla.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(hash, "AES"); // 32 bytes = AES-256
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo derivar la clave de cifrado local", e);
        }
    }
}
