package com.servisoft.botpreservacion;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Bot de Barrido de Preservacion Digital.
 *
 * La conexion Oracle NO se configura como DataSource de Spring al arranque:
 * se construye dinamicamente desde config/bot-config.properties una vez que el
 * wizard del frontend la valida (doc §4.1 paso 3, §12). Por eso se excluye
 * DataSourceAutoConfiguration.
 */
@SpringBootApplication(exclude = DataSourceAutoConfiguration.class)
@EnableScheduling
@EnableAsync
public class BotPreservacionApplication {

    public static void main(String[] args) {
        SpringApplication.run(BotPreservacionApplication.class, args);
    }
}
