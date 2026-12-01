package com.odontosystem.OdontoSystem.mantenimiento;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Tarea de mantenimiento diaria (cronjob): borra lo que ya venció y solo ocupa espacio.
 * <ul>
 *   <li><b>Tokens de sesión</b> ({@code tokens_refresco}) vencidos hace más de {@code dias-tokens} días (30 por
 *       defecto). Ya no sirven para entrar; el panel de estado solo mira los últimos 7 días.</li>
 *   <li><b>Códigos de verificación</b> ({@code otp_verificaciones}) vencidos hace más de {@code dias-codigos} días
 *       (7 por defecto). Un código dura 10 minutos; pasado ese plazo ya no se puede usar.</li>
 * </ul>
 * La telemetría de la web tiene su propia limpieza ({@code TelemetriaWebService.limpiar}).
 * Corre todos los días a las 04:40 de Lima, cuando casi nadie usa el sistema, y deja en el log cuánto borró.
 */
@Service
public class LimpiezaService {

    private static final Logger log = LoggerFactory.getLogger(LimpiezaService.class);

    /**
     * Un token se borra solo si ningún token que lo reemplazó sigue dentro del plazo: así nunca queda un
     * {@code reemplazado_por} apuntando a un token borrado.
     */
    static final String SQL_TOKENS = """
            DELETE FROM tokens_refresco t
            WHERE t.fecha_expiracion < now() - make_interval(days => ?)
              AND NOT EXISTS (SELECT 1 FROM tokens_refresco o
                              WHERE o.reemplazado_por = t.id
                                AND o.fecha_expiracion >= now() - make_interval(days => ?))
            """;

    static final String SQL_CODIGOS = "DELETE FROM otp_verificaciones WHERE expira_en < now() - make_interval(days => ?)";

    public record Resultado(int tokens, int codigos) {}

    private final JdbcTemplate jdbc;
    private final int diasTokens;
    private final int diasCodigos;

    public LimpiezaService(JdbcTemplate jdbc,
                           @Value("${app.mantenimiento.dias-tokens:30}") int diasTokens,
                           @Value("${app.mantenimiento.dias-codigos:7}") int diasCodigos) {
        this.jdbc = jdbc;
        this.diasTokens = Math.max(1, diasTokens);
        this.diasCodigos = Math.max(1, diasCodigos);
    }

    @Scheduled(cron = "0 40 4 * * *", zone = "America/Lima")
    public Resultado limpiar() {
        int tokens = jdbc.update(SQL_TOKENS, diasTokens, diasTokens);
        int codigos = jdbc.update(SQL_CODIGOS, diasCodigos);
        log.info("Limpieza diaria: {} tokens de sesión vencidos y {} códigos de verificación vencidos borrados",
                tokens, codigos);
        return new Resultado(tokens, codigos);
    }
}
