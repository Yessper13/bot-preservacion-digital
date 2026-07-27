package com.servisoft.botpreservacion.repository;

import com.servisoft.botpreservacion.config.ConexionBdService;
import com.servisoft.botpreservacion.model.ConfigCorreoNotificacion;
import com.servisoft.botpreservacion.util.DesencriptadorMercurio;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;

/**
 * Configuracion SMTP para el envio de informes, tomada SIEMPRE de la tabla
 * EXISTENTE de Mercurio MERT_CONFIG_CORREO_NOTIFICACION (doc §11.3): la fila
 * con ESTADO='A'. El Bot no mantiene su propia cuenta de correo; reutiliza la
 * configuracion centralizada que administra Mercurio.
 *
 * La columna CLAVE viaja cifrada con el esquema propio de Mercurio
 * (co.com.servisoft.mercurio.EncriptarDocumento.Desencriptar — DESede/ECB con
 * llave derivada por MD5 de "mercuriomercuriomerc", Base64). Se descifra aqui
 * con DesencriptadorMercurio, que replica ese algoritmo exacto.
 */
@Repository
public class ConfigCorreoNotificacionRepository {

    private static final Logger log = LoggerFactory.getLogger(ConfigCorreoNotificacionRepository.class);

    private final ConexionBdService bd;

    public ConfigCorreoNotificacionRepository(ConexionBdService bd) {
        this.bd = bd;
    }

    /**
     * Configuracion SMTP activa, o null si no hay ninguna fila con ESTADO='A'
     * (o si la BD no esta disponible). Si hubiera mas de una fila activa —no
     * deberia ocurrir— se usa la de menor ID y se deja advertencia en el log.
     */
    public ConfigCorreoNotificacion obtenerActiva() {
        try {
            List<ConfigCorreoNotificacion> activas = bd.jdbc().query("""
                    SELECT ID, CORREO, CLAVE, PUERTO, HOST
                    FROM MERT_CONFIG_CORREO_NOTIFICACION
                    WHERE ESTADO = 'A'
                    ORDER BY ID
                    """, (rs, i) -> new ConfigCorreoNotificacion(
                            rs.getLong("ID"), rs.getString("CORREO"),
                            DesencriptadorMercurio.desencriptar(rs.getString("CLAVE")),
                            parsearPuerto(rs.getString("PUERTO")), rs.getString("HOST")));
            if (activas.isEmpty()) {
                log.warn("No hay ninguna fila con ESTADO='A' en MERT_CONFIG_CORREO_NOTIFICACION; "
                        + "no se enviara la notificacion del informe");
                return null;
            }
            if (activas.size() > 1) {
                log.warn("Hay {} configuraciones con ESTADO='A' en MERT_CONFIG_CORREO_NOTIFICACION; "
                        + "se usa la de menor ID ({})", activas.size(), activas.get(0).id());
            }
            return activas.get(0);
        } catch (Exception e) {
            log.warn("No se pudo leer MERT_CONFIG_CORREO_NOTIFICACION: {}", e.getMessage());
            return null;
        }
    }

    private static int parsearPuerto(String puerto) {
        try {
            return Integer.parseInt(puerto.trim());
        } catch (Exception e) {
            return 25; // valor por defecto si la columna viene vacia o invalida
        }
    }
}
