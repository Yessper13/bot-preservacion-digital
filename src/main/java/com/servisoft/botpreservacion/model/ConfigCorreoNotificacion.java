package com.servisoft.botpreservacion.model;

/**
 * Configuracion SMTP activa de la tabla existente de Mercurio
 * MERT_CONFIG_CORREO_NOTIFICACION (fila con ESTADO='A'). El Bot NO guarda
 * credenciales SMTP propias: siempre notifica los informes de barrido usando
 * esta configuracion centralizada (doc §11.3).
 */
public record ConfigCorreoNotificacion(
        long id,
        String correo,   // remitente y usuario de autenticacion SMTP
        String clave,
        int puerto,
        String host) {
}
